package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * fileQueueFast: replaces FileSystemImpl.updateAsyncTransactions's O(N^2) ArrayList priority insertion and
 * pending.remove(0) shifting with O(1) 10-band priority FIFO queues and O(1) id cancel lookup.
 * Releases the FileSystemImpl spinlock immediately after swapping out `added`, integrates with FileKnobs.inflight()
 * and BootPump.submit(), and preserves exact descending-priority FIFO ordering.
 */
public final class FileQueueFast {
    private FileQueueFast() {}

    static final String FS_IMPL = "zombie/fileSystem/FileSystemImpl";
    static final Guard guard = new Guard("fileQueueFast");

    static final int BANDS = 10;

    /** Pure O(1) priority-bucketed FIFO queue (bands 0..9, highest priority first; FIFO within each band). */
    static final class Queue<T> {
        @SuppressWarnings("unchecked")
        private final ArrayDeque<T>[] bands = new ArrayDeque[BANDS];
        private final HashMap<Integer, T> byId = new HashMap<>();
        private int mask;
        private int size;

        Queue() {
            for (int i = 0; i < BANDS; i++) bands[i] = new ArrayDeque<>();
        }

        static int clampBand(int priority) {
            return priority <= 0 ? 0 : Math.min(BANDS - 1, priority);
        }

        void add(int id, int priority, T item) {
            int b = clampBand(priority);
            bands[b].addLast(item);
            mask |= (1 << b);
            size++;
            byId.put(id, item);
        }

        T pollHighest() {
            if (mask == 0) return null;
            int b = 31 - Integer.numberOfLeadingZeros(mask);
            ArrayDeque<T> q = bands[b];
            T item = q.pollFirst();
            if (q.isEmpty()) mask &= ~(1 << b);
            size--;
            return item;
        }

        T takeById(int id) { return byId.get(id); }

        void forgetId(int id) { byId.remove(id); }

        boolean isEmpty() { return size == 0; }

        int size() { return size; }
    }

    private static final class State {
        final Queue<Object> q = new Queue<>();
        final ArrayList<Object> drainScratch = new ArrayList<>(64);
    }

    private static final IdentityHashMap<Object, State> STATES = new IdentityHashMap<>();
    private static volatile Object lastFs;
    private static volatile State lastState;

    // Bound VarHandles for FileSystemImpl and FileSystemImpl$AsyncItem
    private static volatile boolean bound, bindOk;
    private static VarHandle fInProgress, fPending, fExecutor, fLock, fAdded;
    private static VarHandle fItemId, fItemTask, fItemFuture, fTaskPriority;

    static void init() {
        guard.arm();
    }

    private static boolean bind() {
        if (bound) return bindOk;
        synchronized (FileQueueFast.class) {
            if (bound) return bindOk;
            try {
                Class<?> fs = Class.forName("zombie.fileSystem.FileSystemImpl");
                Class<?> ai = Class.forName("zombie.fileSystem.FileSystemImpl$AsyncItem");
                Class<?> ft = Class.forName("zombie.fileSystem.FileTask");
                fInProgress = Game.field(fs, "inProgress", ArrayList.class);
                fPending = Game.field(fs, "pending", ArrayList.class);
                fExecutor = Game.field(fs, "executor", ExecutorService.class);
                fLock = Game.field(fs, "lock", AtomicBoolean.class);
                fAdded = Game.field(fs, "added", ArrayList.class);
                fItemId = Game.field(ai, "id", int.class);
                fItemTask = Game.field(ai, "task", ft);
                fItemFuture = Game.field(ai, "future", FutureTask.class);
                fTaskPriority = Game.field(ft, "priority", int.class);
                bindOk = fInProgress != null && fPending != null && fExecutor != null && fLock != null && fAdded != null
                    && fItemId != null && fItemTask != null && fItemFuture != null && fTaskPriority != null;
            } catch (Throwable t) {
                bindOk = false;
            }
            bound = true;
            return bindOk;
        }
    }

    private static State stateFor(Object fs) {
        if (fs == lastFs) return lastState;
        synchronized (STATES) {
            State s = STATES.computeIfAbsent(fs, k -> new State());
            lastFs = fs;
            lastState = s;
            return s;
        }
    }

    // ---- hooks ----

    /** FileSystemImpl.updateAsyncTransactions entry: true when handled here, false to fall back to stock. */
    @SuppressWarnings("unchecked")
    public static boolean update(Object fs) {
        if (!guard.on || !bind()) return false;
        try {
            State st = stateFor(fs);
            ArrayList<Object> inProgress = (ArrayList<Object>) fInProgress.get(fs);
            ArrayList<Object> pending = (ArrayList<Object>) fPending.get(fs);
            ExecutorService executor = (ExecutorService) fExecutor.get(fs);
            AtomicBoolean lock = (AtomicBoolean) fLock.get(fs);
            ArrayList<Object> added = (ArrayList<Object>) fAdded.get(fs);

            int limit = FileKnobs.inflight();

            // 1. Drain completed in-progress tasks (same contract as stock, up to limit).
            int checkN = Math.min(inProgress.size(), limit);
            for (int i = 0; i < checkN; i++) {
                Object item = inProgress.get(i);
                FutureTask<Object> fut = (FutureTask<Object>) fItemFuture.get(item);
                if (!fut.isDone()) continue;
                inProgress.remove(i);
                i--;
                checkN--;
                zombie.fileSystem.FileTask task = (zombie.fileSystem.FileTask) fItemTask.get(item);
                if (!fut.isCancelled()) {
                    Object res = null;
                    try { res = fut.get(); }
                    catch (Throwable ex) { zombie.core.logger.ExceptionLogger.logException(ex, task.getErrorMessage()); }
                    task.handleResult(res);
                }
                task.done();
                fItemTask.set(item, null);
                fItemFuture.set(item, null);
            }

            // 2. Migrate any legacy items already in `pending` (e.g. queued before guard armed).
            if (!pending.isEmpty()) {
                for (int i = 0; i < pending.size(); i++) {
                    Object item = pending.get(i);
                    zombie.fileSystem.FileTask task = (zombie.fileSystem.FileTask) fItemTask.get(item);
                    int prio = task == null ? 5 : (int) fTaskPriority.get(task);
                    st.q.add((int) fItemId.get(item), prio, item);
                }
                pending.clear();
            }

            // 3. Swap out `added` under the spinlock in O(k) and release lock immediately before bucketing.
            ArrayList<Object> scratch = st.drainScratch;
            scratch.clear();
            while (!lock.compareAndSet(false, true)) Thread.onSpinWait();
            try {
                if (!added.isEmpty()) {
                    scratch.addAll(added);
                    added.clear();
                }
            } finally {
                lock.set(false);
            }
            for (int i = 0; i < scratch.size(); i++) {
                Object item = scratch.get(i);
                zombie.fileSystem.FileTask task = (zombie.fileSystem.FileTask) fItemTask.get(item);
                int prio = task == null ? 5 : (int) fTaskPriority.get(task);
                st.q.add((int) fItemId.get(item), prio, item);
            }
            scratch.clear();

            // 4. Dispatch highest-priority queued items up to `limit` in O(1) per item.
            int slots = limit - inProgress.size();
            while (slots > 0 && !st.q.isEmpty()) {
                Object item = st.q.pollHighest();
                int id = (int) fItemId.get(item);
                st.q.forgetId(id);
                FutureTask<Object> fut = (FutureTask<Object>) fItemFuture.get(item);
                zombie.fileSystem.FileTask task = (zombie.fileSystem.FileTask) fItemTask.get(item);
                if (fut.isCancelled()) {
                    task.done();
                    continue;
                }
                inProgress.add(item);
                BootPump.submit(executor, fut);
                slots--;
            }
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** FileSystemImpl.cancelAsync(int) entry: true when found and cancelled in O(1) from our buckets. */
    @SuppressWarnings("unchecked")
    public static boolean cancel(Object fs, int id) {
        if (!guard.on || id == -1 || !bind()) return false;
        try {
            State st = stateFor(fs);
            Object item = st.q.takeById(id);
            if (item == null) return false;
            FutureTask<Object> fut = (FutureTask<Object>) fItemFuture.get(item);
            if (fut != null) fut.cancel(false);
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** FileSystemImpl.hasWork() entry: true when our buckets hold pending items. */
    public static boolean hasQueued(Object fs) {
        if (!guard.on) return false;
        State st = fs == lastFs ? lastState : null;
        if (st == null) {
            synchronized (STATES) { st = STATES.get(fs); }
        }
        return st != null && !st.q.isEmpty();
    }

    // ---- bytecode rewrite (body-only, addsFields = false; composes with fileInflight and bootPump) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(FS_IMPL)) return pzbutter.Miss.because("FileQueueFast.rewrite: !m.thisClass().asInternalName().equals(FS_IMPL)");
        if (Rewrites.method(m, "updateAsyncTransactions", "()V") == null
                || Rewrites.method(m, "cancelAsync", "(I)V") == null
                || Rewrites.method(m, "hasWork", "()Z") == null) return pzbutter.Miss.because("FileQueueFast.rewrite: || Rewrites.method(m, \"hasWork\", \"()Z\") == null)");
        ClassDesc fqf = ClassDesc.of("pzbutter.FileQueueFast");
        CodeTransform updT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.aload(0).invokestatic(fqf, "update", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object))
                    .ifeq(stock).return_().labelBinding(stock);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform canT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.aload(0).iload(1).invokestatic(fqf, "cancel", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_int))
                    .ifeq(stock).return_().labelBinding(stock);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        CodeTransform workT = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.aload(0).invokestatic(fqf, "hasQueued", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object))
                    .ifeq(stock).iconst_1().ireturn().labelBinding(stock);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("updateAsyncTransactions") && mm.methodType().equalsString("()V"), updT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("cancelAsync") && mm.methodType().equalsString("(I)V"), canT));
        out = cf.transformClass(cf.parse(out), ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("hasWork") && mm.methodType().equalsString("()Z"), workT));
        return out;
    }
}

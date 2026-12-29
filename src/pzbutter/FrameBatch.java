package pzbutter;
// TODO: Variant rounds (V-035)

import java.util.function.IntConsumer;

/**
 * The frame worker pool (frameThreads): runs indexed tasks on PZ Butter's {@link LuaGate.Worker} threads (made with
 * {@link LuaGate#worker}) and the calling thread. Contract:
 * <ul>
 * <li>{@link #run}: {@code task.accept(i)} exactly once for each i in [0, n), on the workers and the calling thread; returns
 * when every index has ended; then rethrows the first Throwable a task threw (RuntimeExceptions and Errors pass through as
 * is, other Throwables are wrapped in a RuntimeException), the others counted in {@link #suppressed}.</li>
 * <li>The caller waits only through {@code LuaGate.awaitYielding(() -> done)} (a worker that reaches Lua gets the token);
 * the worker that ends the last index calls {@code LuaGate.wakeOwner()}.</li>
 * <li>{@code n < 2}, no pool, or a call while a batch runs (nested, or from another thread) runs inline on the calling thread.</li>
 * <li>{@link #start}: {@code width - 1} daemon worker threads named {@code "PZButter-frame-" + i}, idle between batches; a
 * start failure leaves no pool and calls {@code guard.fail}.</li>
 * <li>{@link #width}: 1 without a pool. {@link #stopForTest}: stops and joins the threads, no pool afterwards.</li>
 * </ul>
 */
public final class FrameBatch {
    private FrameBatch() {}

    /** On while the pool exists. */
    static final Guard guard = new Guard("frameThreads");

    /** Task Throwables after the first one, counted. */
    static final java.util.concurrent.atomic.AtomicLong suppressed = new java.util.concurrent.atomic.AtomicLong();

    private static int pending;                                 // width to start at the first frame after the claim

    /** Auto-clamps default frameThreads (2) to 0 on <= 4 logical cores so low-core CPUs don't oversubscribe; explicit > 2 is respected. */
    static int effectiveThreads(int raw, int cores) {
        if (raw <= 1) return 0;
        if (cores < 6 && raw == 2 && Settings.raw("frameThreads") == null) return 0;
        return raw;
    }

    static void init() {
        int w = Settings.enabled ? effectiveThreads(Settings.num("frameThreads"), Runtime.getRuntime().availableProcessors()) : 0;
        pending = w > 1 && Preload.active() && LuaGate.guard.on ? w : 0;
        guard.on = false;
    }

    /** Every frame (game thread) until the pool runs: the gate is claimed by the first frameYield, then the pool starts. */
    static void frameTick() {
        if (pending == 0 || !LuaGate.available()) return;
        int w = pending;
        pending = 0;
        start(w);
    }

    // ---- pool (variant A: packed-long ranges with stealing, semaphore wake, summed per-participant counts) ----

    private static final int STRIDE = 8;                        // longs per slot: [range lo<<32|hi, done count, padding]

    private static final class Batch {
        int n;
        final int slots;
        IntConsumer task;
        final java.util.concurrent.atomic.AtomicLongArray a;
        final java.util.concurrent.atomic.AtomicInteger ticket = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicLong supp = new java.util.concurrent.atomic.AtomicLong();
        /** animatorPipeline: workers take indices in queue order from one counter and flag each as it ends; the caller takes none. */
        boolean ordered;
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicIntegerArray doneFlags;

        /** One per pool (audit N-06): the pool runs one batch at a time ({@code busy}), so {@link #reset} reuses it. */
        Batch(int width) {
            slots = width;
            a = new java.util.concurrent.atomic.AtomicLongArray(width * STRIDE);
        }

        /** Game thread, before the semaphore release that wakes the workers (that release publishes every field). */
        void reset(int n, IntConsumer task, boolean ordered) {
            // A worker still inside the last batch (finishing its last steal or its wake call) must be out before its slot
            // identity can be handed out again; one that has not entered yet reads the new batch and is fine.
            while (active.get() != 0) Thread.onSpinWait();
            this.n = n; this.task = task; this.ordered = ordered;
            ticket.set(0); err.set(null); supp.set(0); next.set(0);
            remaining.set(n);
            if (ordered) {
                if (doneFlags == null || doneFlags.length() < n) doneFlags = new java.util.concurrent.atomic.AtomicIntegerArray(Math.max(n, 64));
                else for (int i = 0; i < n; i++) doneFlags.set(i, 0);
            }
            for (int i = 0; i < a.length(); i++) a.set(i, 0);
            if (ordered) return;
            int w = slots - 1, per = n / w, rem = n % w, lo = 0;
            for (int s = 1; s <= w; s++) {                      // slot 0 is the caller: it owns no range
                int hi = lo + per + (s <= rem ? 1 : 0);
                a.set(s * STRIDE, (long) lo << 32 | hi);
                lo = hi;
            }
        }

        /** Tasks not yet ended. */
        final java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger();

        boolean done() { return remaining.get() == 0; }

        /** Own front, one index; -1 when the own range is empty. */
        int takeOwn(int slot) {
            int at = slot * STRIDE;
            for (;;) {
                long r = a.get(at);
                int lo = (int) (r >>> 32), hi = (int) r;
                if (lo >= hi) return -1;
                if (a.compareAndSet(at, r, (long) (lo + 1) << 32 | hi)) return lo;
            }
        }

        /** Out of own work: a worker takes the back half of a victim's range, the caller (slot 0) a single index; -1 when nothing is left. */
        int steal(int slot) {
            for (int k = 1; k < slots; k++) {
                int v = (slot + k) % slots, at = v * STRIDE;
                for (;;) {
                    long r = a.get(at);
                    int lo = (int) (r >>> 32), hi = (int) r;
                    if (lo >= hi) break;
                    int mid = slot == 0 ? hi - 1 : (lo + hi) >>> 1;
                    if (!a.compareAndSet(at, r, (long) lo << 32 | mid)) continue;
                    if (mid + 1 < hi) a.set(slot * STRIDE, (long) (mid + 1) << 32 | hi);
                    return mid;
                }
            }
            return -1;
        }

        void work(int slot) {
            if (ordered) {
                for (;;) {
                    int i = next.getAndIncrement();
                    if (i >= n) break;
                    try { task.accept(i); }
                    catch (Throwable t) { if (!err.compareAndSet(null, t)) supp.incrementAndGet(); }
                    doneFlags.set(i, 1);
                    remaining.decrementAndGet();
                }
            } else {
                for (;;) {
                    int i = takeOwn(slot);
                    if (i < 0 && (i = steal(slot)) < 0) break;
                    try { task.accept(i); }
                    catch (Throwable t) { if (!err.compareAndSet(null, t)) supp.incrementAndGet(); }
                    remaining.decrementAndGet();
                }
            }
            if (done()) LuaGate.wakeOwner();
        }
    }

    private static final java.util.concurrent.Semaphore wake = new java.util.concurrent.Semaphore(0);
    private static final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    private static Thread[] pool;
    private static volatile boolean stopping;
    private static final java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();   // workers between wake and leaving a batch
    private static Batch shared;                                // made with the pool
    private static Batch cur;                                   // plain: ordered by the semaphore's release/acquire

    private static void workerLoop() {
        while (!stopping) {
            try { wake.acquire(); } catch (InterruptedException e) { continue; }
            active.incrementAndGet();
            try {
                Batch b = cur;
                if (b == null) continue;
                int slot = 1 + b.ticket.getAndIncrement();
                if (slot < b.slots) {
                    try { b.work(slot); }
                    catch (Throwable t) { try { guard.fail(t); } catch (Throwable ignored) {} }
                }
            } finally { active.decrementAndGet(); }
        }
    }

    /** Starts width - 1 workers; sets guard.on when the pool runs. */
    static void start(int width) {
        if (width < 2 || pool != null) return;
        Thread[] ts = new Thread[width - 1];
        try {
            stopping = false;
            wake.drainPermits();
            for (int i = 0; i < ts.length; i++) {
                ts[i] = LuaGate.worker(FrameBatch::workerLoop, "PZButter-frame-" + i, i + 1);
                ts[i].start();
            }
        } catch (Throwable t) {
            stopping = true;
            wake.release(ts.length);
            for (Thread x : ts) if (x != null) x.interrupt();
            pool = null;
            guard.fail(t);
            return;
        }
        shared = new Batch(ts.length + 1);
        pool = ts;
        guard.on = true;
    }

    /**
     * What the chunked per-bucket batches share (ActionBatch, PostBatch, SepBatch): one per-thread context and the chunk loop.
     * Counters and status lines stay in each class (their text is pinned by tests).
     */
    static final class Phase<C> {
        private final ThreadLocal<C> ctx;
        /** Per-Phase BatchPay table so ActionBatch/PostBatch/SepBatch do not collide on Phase's single lambda class. */
        private final BatchPay.Pay[] pays = BatchPay.table();
        Phase(java.util.function.Supplier<C> make) { ctx = ThreadLocal.withInitial(make); }

        /** This thread's context. */
        C ctx() { return ctx.get(); }

        /** {@code item.accept(ctx, i)} once for each i in [0, n), in chunks of {@code chunk} per pool task; first Throwable rethrown as {@link #run}. */
        void runChunked(int n, int chunk, java.util.function.ObjIntConsumer<C> item) {
            int tasks = (n + chunk - 1) / chunk;
            runWithPay(tasks, BatchPay.guard.on ? pays[BatchPay.bucket(tasks)] : null, t -> {
                C c = ctx.get();
                for (int i = t * chunk, to = Math.min(n, i + chunk); i < to; i++) item.accept(c, i);
            });
        }
    }

    static int width() { Thread[] p = pool; return p == null ? 1 : p.length + 1; }

    private static volatile Pipe behind;

    /** Frees the pool from a finished flight left behind (animBatchAsync holds one from post-update to post-update). Never waits. */
    private static void reclaim() {
        Pipe p = behind;
        if (p == null || p.owner != Thread.currentThread() || !p.b.done()) return;
        behind = null;
        p.end.run();
    }

    public static void run(int n, IntConsumer task) {
        runWithPay(n, BatchPay.guard.on ? BatchPay.of(task, n) : null, task);
    }

    private static void runWithPay(int n, BatchPay.Pay pay, IntConsumer task) {
        reclaim();
        Thread[] p = pool;
        if (n < 2 || p == null) { inline(n, task); return; }
        if (pay == null) { runWide(n, p, task); return; }
        int d = pay.decide();
        boolean workers = (d & 1) != 0;
        if ((d & 2) == 0) {   // ~97% steady-state fast path: zero System.nanoTime() syscalls
            if (workers) runWide(n, p, task); else inline(n, task);
            return;
        }
        long t0 = System.nanoTime();
        if (workers) { if (!runWide(n, p, task)) return; }   // pool busy: don't record or drop probe
        else inline(n, task);
        pay.finishTimed(workers, System.nanoTime() - t0, n);
    }

    /** On the workers and this thread; false when the pool was busy and it ran here alone. */
    private static boolean runWide(int n, Thread[] p, IntConsumer task) {
        if (!busy.compareAndSet(false, true)) { inline(n, task); return false; }
        Throwable first;
        try {
            Batch b = shared;
            b.reset(n, task, false);
            cur = b;
            wake.release(p.length);
            b.work(0);
            if (!b.done()) LuaGate.awaitYielding(b::done);
            cur = null;
            first = b.err.get();
            suppressed.addAndGet(b.supp.get());
        } finally { busy.set(false); }
        if (first != null) rethrow(first);
        return true;
    }

    /** A running ordered batch: await(k) returns once task k ended; finish() waits for the rest and frees the pool. */
    static final class Pipe {
        private final Batch b;
        private Runnable end;
        private Thread owner;
        private Pipe(Batch b) { this.b = b; }

        /** This flight runs behind its caller: the next batch this thread asks for ends it with {@code end}, once every task is done. */
        void behind(Runnable end) {
            this.end = end;
            owner = Thread.currentThread();
            FrameBatch.behind = this;
        }

        void await(int k) {
            if (b.doneFlags.get(k) == 0) LuaGate.awaitYielding(() -> b.doneFlags.get(k) != 0);
        }

        // TODO: Variant rounds (V-030)
        /** The caller takes the tasks no worker has started yet, in queue order (slot 0 owns no range in an ordered batch). */
        void help() { b.work(0); }

        void finish() {
            Throwable first;
            if (FrameBatch.behind == this) FrameBatch.behind = null;
            try {
                if (!b.done()) LuaGate.awaitYielding(b::done);
                cur = null;
                first = b.err.get();
                suppressed.addAndGet(b.supp.get());
            } finally { busy.set(false); }
            if (first != null) rethrow(first);
        }
    }

    /** Starts n tasks on the workers in queue order and returns at once; null when the pool is not free (the caller runs the batch the old way). */
    static Pipe startPipe(int n, IntConsumer task) {
        reclaim();
        Thread[] p = pool;
        if (n < 1 || p == null || !busy.compareAndSet(false, true)) return null;
        Batch b = shared;
        b.reset(n, task, true);
        cur = b;
        wake.release(p.length);
        return new Pipe(b);
    }

    private static void inline(int n, IntConsumer task) {
        Throwable first = null;
        for (int i = 0; i < n; i++) {
            try { task.accept(i); }
            catch (Throwable t) { if (first == null) first = t; else suppressed.incrementAndGet(); }
        }
        if (first != null) rethrow(first);
    }

    private static void rethrow(Throwable t) {
        if (t instanceof Error e) throw e;
        if (t instanceof RuntimeException e) throw e;
        throw new RuntimeException(t);
    }

    static void stopForTest() throws InterruptedException {
        behind = null;
        Thread[] p = pool;
        pool = null;
        guard.on = false;
        if (p == null) return;
        stopping = true;
        wake.release(p.length);
        for (Thread t : p) t.interrupt();
        for (Thread t : p) t.join();
        stopping = false;
        wake.drainPermits();
        cur = null;
    }
}

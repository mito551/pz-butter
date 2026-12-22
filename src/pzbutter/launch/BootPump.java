package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E1 bootPump (split from BootFast and BootRewrites, C-442). */
public final class BootPump {
    private BootPump() {}

    static final Object PUMP_LOCK = new Object();

    static volatile boolean pumpOn, pumpPaused;

    static volatile Thread pumpThread;

    static volatile long pumpStartNs, pumpCalls, pumpThrows;

    static volatile Runnable pumpTask;

    static volatile java.util.function.BooleanSupplier pumpWork = () -> false;

    static long pumpSleepMs = 3;

    /**
     * A daemon thread calls the file system's updateAsyncTransactions every 3 ms from GameWindow.init until the main thread's own pumping starts
     * (mainThreadStart), so queued texture pages and animations decode during the boot instead of waiting for the first frame. The first three
     * throwables are logged, the rest counted. One call at a time (the pause and the main thread's own pumping wait for a call in flight).
     */
    public static void pumpStart(Runnable updateAsyncTransactions, java.util.function.BooleanSupplier hasWork) {
        synchronized (PUMP_LOCK) {
            if (pumpThread != null) return;
            pumpTask = updateAsyncTransactions;
            pumpWork = hasWork;
            pumpCalls = 0; pumpThrows = 0; pumpPaused = false; pumpOn = true;
            pumpStartNs = System.nanoTime();
            pumpDone.drainPermits();
            FileKnobs.pumping = true;
            Thread t = Threads.daemon(BootPump::pumpLoop, "PZButter-boot-pump");
            pumpThread = t;
            t.start();
        }
    }

    static void pumpLoop() {
        while (pumpOn) {
            synchronized (PUMP_LOCK) {
                if (pumpOn && !pumpPaused) {
                    try { pumpTask.run(); pumpCalls++; }
                    catch (Throwable t) { if (++pumpThrows <= 3) Log.say("boot pump: " + t); }
                }
            }
            // until a file task finishes; the timeout covers work that no task of the pool announces
            try { if (pumpDone.tryAcquire(pumpSleepMs, java.util.concurrent.TimeUnit.MILLISECONDS)) pumpDone.drainPermits(); }
            catch (InterruptedException e) { return; }
        }
    }

    static final java.util.concurrent.Semaphore pumpDone = new java.util.concurrent.Semaphore(0);

    /** In place of FileSystemImpl's executor.submit: while the pump runs, a finished task wakes it. */
    public static java.util.concurrent.Future<?> submit(java.util.concurrent.ExecutorService pool, Runnable task) {
        if (!pumpOn) return pool.submit(task);
        return pool.submit(() -> {
            try { task.run(); }
            finally { pumpDone.release(); }
        });
    }

    /** bootFileThreads: -1 is cores - 6, at least 2; 0 leaves the pool alone. */
    static int bootThreads(int raw, int cores) { return raw < 0 ? Math.max(2, cores - 6) : raw; }

    /** Whether the pump is paused now (by a boot step that pumps the file system itself). */
    public static boolean pumpPaused() { return pumpPaused; }

    /** While paused (the main thread loads fonts) no call is in flight when this returns. */
    public static void pumpPause(boolean paused) {
        pumpPaused = paused;
        if (paused) synchronized (PUMP_LOCK) { /* waits for a call in flight */ }
    }

    /** Idempotent. Stops the thread (waiting for a call in flight) and logs what it did. */
    public static void pumpStop() {
        Thread t;
        synchronized (PUMP_LOCK) {
            t = pumpThread;
            if (t == null) return;
            pumpOn = false;
            pumpThread = null;
            FileKnobs.pumping = false;
        }
        try { FileKnobs.bootPool(0); } catch (Throwable e) { FileKnobs.guard.fail(e); }
        t.interrupt();
        try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        boolean work;
        try { work = pumpWork.getAsBoolean(); } catch (Throwable e) { work = false; }
        Log.say("boot pump: " + pumpCalls + " calls, " + pumpThrows + " failed, " + (System.nanoTime() - pumpStartNs) / 1_000_000 + " ms, work " + (work ? "remains" : "done"));
    }

    /** The GameWindow.init hook: the real file system. */
    public static void pumpStartNow() {
        try {
            FileKnobs.bootPool(bootThreads(Settings.num("bootFileThreads"), Runtime.getRuntime().availableProcessors()));
            pumpStart(() -> { var fs = zombie.GameWindow.fileSystem; if (fs != null) fs.updateAsyncTransactions(); },
                () -> { var fs = zombie.GameWindow.fileSystem; return fs != null && fs.hasWork(); });
        } catch (Throwable t) {
            Log.say("boot pump: not started: " + t);
        }
    }

    /**
     * E1 bootPump: GameWindow.init starts the pump, initFonts pauses it around its own loop, mainThreadStart stops it after enter().
     * Each of the three methods gets exactly one change; any other shape returns null.
     */
    static byte[] bootPump(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("BootPump.bootPump: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.BootPump");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void), vz = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean);
        int[] seen = {0, 0, 0};
        java.lang.classfile.CodeTransform init = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, "pumpStartNow", v); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        java.lang.classfile.CodeTransform fonts = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.iconst_1().invokestatic(bf, "pumpPause", vz); seen[1]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction) cb.iconst_0().invokestatic(bf, "pumpPause", vz);
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform start = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("enter") && i.owner().asInternalName().equals(Rewrites.GW)) {
                    cb.invokestatic(bf, "pumpStop", v);   // enter() pumps the file system itself (ModelManager.create), so the pump is gone before it
                    seen[2]++;
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                if (n.equals("init") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(init)); return; }
                if (n.equals("initFonts") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(fonts)); return; }
                if (n.equals("mainThreadStart") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(start)); return; }
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 ? out : null;
    }

    /** E1 bootPump, Plan 33 I4 beat: FileSystemImpl's one ExecutorService.submit(Runnable) goes through BootPump.submit. */
    static byte[] pumpSubmit(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/fileSystem/FileSystemImpl")) return pzbutter.Miss.because("BootPump.pumpSubmit: !m.thisClass().asInternalName().equals(\"zombie/fileSystem/FileSystemImpl\")");
        ClassDesc bf = ClassDesc.of("pzbutter.BootPump"), service = ClassDesc.of("java.util.concurrent.ExecutorService"),
            future = ClassDesc.of("java.util.concurrent.Future"), runnable = ClassDesc.of("java.lang.Runnable");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/util/concurrent/ExecutorService")
                    && i.name().equalsString("submit") && i.type().equalsString("(Ljava/lang/Runnable;)Ljava/util/concurrent/Future;")) {
                seen[0]++;
                cb.invokestatic(bf, "submit", MethodTypeDesc.of(future, service, runnable));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> true, ct));
        return seen[0] == 1 ? out : null;
    }
}

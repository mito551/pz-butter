package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.concurrent.locks.LockSupport;

/**
 * asyncChunkSave: decouples ChunkSaveWorker.Update(IsoChunk) from WorldStreamer.threadLoop onto a dedicated
 * low-priority daemon thread so saving unloaded chunks behind a driving car never stalls loading incoming chunks ahead.
 * If the chunk WorldStreamer wants to load is still in toSaveQueue, it is flushed synchronously under SAVE_LOCK first;
 * SaveNow() waits for any in-flight background save under SAVE_LOCK so saves remain 100% consistent.
 */
public final class AsyncChunkSave {
    private AsyncChunkSave() {}

    static final String WORLD_STREAMER = "zombie/iso/WorldStreamer";
    static final String CHUNK_SAVE = "zombie/iso/ChunkSaveWorker";
    static final Guard guard = new Guard("asyncChunkSave");

    private static final Object SAVE_LOCK = new Object();
    private static volatile Thread writerThread;
    private static volatile zombie.iso.ChunkSaveWorker activeWorker;
    private static volatile boolean stopping;

    private static volatile boolean bound, bindOk;
    private static VarHandle fQueuedChunk;

    static long offloaded, syncFlushes, bgWrites;

    static void init() {
        guard.arm();
        stopping = false;
    }

    private static boolean bind() {
        if (bound) return bindOk;
        synchronized (AsyncChunkSave.class) {
            if (bound) return bindOk;
            try {
                Class<?> qs = Class.forName("zombie.iso.ChunkSaveWorker$QueuedSave");
                fQueuedChunk = Game.field(qs, "chunk", zombie.iso.IsoChunk.class);
                bindOk = fQueuedChunk != null;
            } catch (Throwable t) {
                bindOk = false;
            }
            bound = true;
            return bindOk;
        }
    }

    /** True if the chunk being loaded currently has a pending unsaved entry at the same (wx, wy) in toSaveQueue. */
    static boolean isPendingCoord(zombie.iso.ChunkSaveWorker worker, zombie.iso.IsoChunk chunk) {
        if (chunk == null || worker.toSaveQueue.isEmpty() || !bind()) return false;
        int wx = chunk.wx, wy = chunk.wy;
        for (Object qs : worker.toSaveQueue) {
            if (qs == null) continue;
            zombie.iso.IsoChunk c = (zombie.iso.IsoChunk) fQueuedChunk.get(qs);
            if (c != null && c.wx == wx && c.wy == wy) return true;
        }
        return false;
    }

    private static void ensureWriter(zombie.iso.ChunkSaveWorker worker) {
        activeWorker = worker;
        Thread t = writerThread;
        if (t != null && t.isAlive()) {
            LockSupport.unpark(t);
            return;
        }
        synchronized (AsyncChunkSave.class) {
            t = writerThread;
            if (t == null || !t.isAlive()) {
                stopping = false;
                t = new Thread(AsyncChunkSave::writerLoop, "PZButter-ChunkSave");
                t.setDaemon(true);
                t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
                writerThread = t;
                t.start();
            }
        }
        LockSupport.unpark(t);
    }

    private static void writerLoop() {
        while (!stopping) {
            zombie.iso.ChunkSaveWorker w = activeWorker;
            if (w == null || !guard.on || w.toSaveQueue.isEmpty()) {
                LockSupport.parkNanos(50_000_000L);
                continue;
            }
            try {
                synchronized (SAVE_LOCK) {
                    if (!w.toSaveQueue.isEmpty()) {
                        w.Update(null);
                        bgWrites++;
                    }
                }
            } catch (Throwable t) {
                guard.fail(t);
                LockSupport.parkNanos(100_000_000L);
            }
        }
    }

    /** Replaces ChunkSaveWorker.Update(IsoChunk) inside WorldStreamer.threadLoop. */
    public static void onStreamerUpdate(zombie.iso.ChunkSaveWorker worker, zombie.iso.IsoChunk loadingChunk) {
        if (!guard.on || Side.server()) {
            worker.Update(loadingChunk);
            return;
        }
        try {
            // Update() is what clears `saving`, and the streamer skips its sleep while it is set: an early return must clear it, or
            // a queue drained by the writer or a sync flush leaves World Streamer spinning a full core
            if (worker.toSaveQueue.isEmpty()) { worker.saving = false; return; }
            if (loadingChunk != null && isPendingCoord(worker, loadingChunk)) {
                synchronized (SAVE_LOCK) {
                    worker.Update(loadingChunk);
                    syncFlushes++;
                }
                return;
            }
            offloaded++;
            ensureWriter(worker);
            if (loadingChunk == null) LockSupport.parkNanos(1_000_000L);   // idle streamer, writer busy: do not spin beside it
        } catch (Throwable t) {
            guard.fail(t);
            worker.Update(loadingChunk);
        }
    }

    /** Called at ChunkSaveWorker.SaveNow entry so synchronous saves serialize cleanly against any active bg write. */
    public static void beforeSaveNow() {
        if (!guard.on) return;
        synchronized (SAVE_LOCK) {
            // Acquiring SAVE_LOCK guarantees no concurrent writerLoop iteration is mid-write.
        }
    }

    static void stopForTest() {
        stopping = true;
        Thread t = writerThread;
        if (t != null) LockSupport.unpark(t);
    }

    // ---- bytecode rewrites (body-only, addsFields = false) ----

    static byte[] rewriteStreamer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WORLD_STREAMER)) return pzbutter.Miss.because("AsyncChunkSave.rewriteStreamer: !m.thisClass().asInternalName().equals(WORLD_STREAMER)");
        if (Rewrites.method(m, "threadLoop", "()V") == null) return pzbutter.Miss.because("AsyncChunkSave.rewriteStreamer: Rewrites.method(m, \"threadLoop\", \"()V\") == null");
        ClassDesc acs = ClassDesc.of("pzbutter.AsyncChunkSave");
        ClassDesc csw = ClassDesc.of("zombie.iso.ChunkSaveWorker");
        ClassDesc ic = ClassDesc.of("zombie.iso.IsoChunk");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL
                    && i.owner().asInternalName().equals(CHUNK_SAVE)
                    && i.name().equalsString("Update") && i.type().equalsString("(Lzombie/iso/IsoChunk;)V")) {
                hits[0]++;
                cb.invokestatic(acs, "onStreamerUpdate", MethodTypeDesc.of(ConstantDescs.CD_void, csw, ic));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("threadLoop") && mm.methodType().equalsString("()V"), ct));
        return hits[0] >= 1 ? out : pzbutter.Miss.because("AsyncChunkSave.rewriteStreamer: hits[0] == 0");
    }

    static byte[] rewriteSaveWorker(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNK_SAVE)) return pzbutter.Miss.because("AsyncChunkSave.rewriteSaveWorker: !m.thisClass().asInternalName().equals(CHUNK_SAVE)");
        if (Rewrites.method(m, "SaveNow", "()V") == null) return pzbutter.Miss.because("AsyncChunkSave.rewriteSaveWorker: Rewrites.method(m, \"SaveNow\", \"()V\") == null");
        ClassDesc acs = ClassDesc.of("pzbutter.AsyncChunkSave");
        int[] hits = {0};
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                hits[0]++;
                cb.invokestatic(acs, "beforeSaveNow", MethodTypeDesc.of(ConstantDescs.CD_void));
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("SaveNow"), ct));
        return hits[0] >= 1 ? out : null;
    }
}

package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import zombie.iso.ChunkSaveWorker;
import zombie.iso.IsoChunk;

/**
 * hotsaveIntervalSec companion rewrite on ChunkSaveWorker:
 * - removeCompletedJobs() is called on every AddHotSave/Add, linearly scanning the entire toSaveMap HashMap on every queued
 *   chunk (O(N^2) during driving/hot-save bursts). Tracking completed WriteQueuedSave calls lets removeCompletedJobs() return
 *   in O(1) whenever nothing finished since the last sweep, while still sweeping identically whenever a save completed.
 */
public final class HotSaveFast {
    private HotSaveFast() {}

    static final String WORKER = "zombie/iso/ChunkSaveWorker";
    private static final ClassDesc CD_SELF = ClassDesc.of("pzbutter.HotSaveFast");
    private static final ClassDesc CD_WORKER = ClassDesc.of("zombie.iso.ChunkSaveWorker");

    private static final AtomicInteger completed = new AtomicInteger();
    /** Loaded by the first call in the game, never by a rewrite: a game class loaded while a class is being patched misses its own patches. */
    private static final class H {
        static final VarHandle TO_SAVE_MAP = Game.field(ChunkSaveWorker.class, "toSaveMap", HashMap.class);
        static final VarHandle QS_CHUNK = loadQsChunk();
    }

    private static VarHandle loadQsChunk() {
        try {
            Class<?> qs = Class.forName("zombie.iso.ChunkSaveWorker$QueuedSave");
            return Game.field(qs, "chunk", IsoChunk.class);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Called at WriteQueuedSave exit once a job's chunk field is nulled. */
    public static void onWriteDone() {
        completed.incrementAndGet();
    }

    /** O(1) fast skip when no save completed since the previous sweep; otherwise performs stock's exact removeIf. */
    @SuppressWarnings("unchecked")
    public static void removeCompleted(ChunkSaveWorker worker) {
        if (completed.get() == 0) return;
        completed.set(0);
        HashMap<IsoChunk, Object> map = (HashMap<IsoChunk, Object>) H.TO_SAVE_MAP.get(worker);
        if (map == null || map.isEmpty()) return;
        map.entrySet().removeIf(e -> H.QS_CHUNK.get(e.getValue()) == null);
    }

    static void resetForTest() { completed.set(0); }

    /** The class reads or writes this field: asked of its class file, because looking the field up would load the class while it is patched. */
    private static boolean uses(ClassModel m, String owner, String name, String type) {
        for (var e : m.constantPool())
            if (e instanceof java.lang.classfile.constantpool.FieldRefEntry f && f.owner().asInternalName().equals(owner) && f.name().equalsString(name) && f.type().equalsString(type)) return true;
        return false;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WORKER)) return Miss.because("HotSaveFast.rewrite: wrong class");
        if (!uses(m, WORKER, "toSaveMap", "Ljava/util/HashMap;") || !uses(m, WORKER + "$QueuedSave", "chunk", "Lzombie/iso/IsoChunk;")) return Miss.because("HotSaveFast.rewrite: the queue's fields are missing");
        if (Rewrites.method(m, "removeCompletedJobs", "()V") == null
                || Rewrites.method(m, "WriteQueuedSave", "(Lzombie/iso/ChunkSaveWorker$QueuedSave;)V") == null) {
            return Miss.because("HotSaveFast.rewrite: methods missing");
        }
        ClassTransform ct = (cb, el) -> {
            if (el instanceof MethodModel mm) {
                String name = mm.methodName().stringValue();
                String desc = mm.methodType().stringValue();
                if (name.equals("removeCompletedJobs") && desc.equals("()V")) {
                    cb.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                        @Override public void atStart(CodeBuilder b) {
                            b.aload(0).invokestatic(CD_SELF, "removeCompleted", MethodTypeDesc.of(ConstantDescs.CD_void, CD_WORKER)).return_();
                        }
                        @Override public void accept(CodeBuilder b, CodeElement e) {}
                    }));
                    return;
                }
                if (name.equals("WriteQueuedSave") && desc.equals("(Lzombie/iso/ChunkSaveWorker$QueuedSave;)V")) {
                    cb.transformMethod(mm, MethodTransform.transformingCode((b, e) -> {
                        if (e instanceof ReturnInstruction r && r.opcode() == Opcode.RETURN) {
                            b.invokestatic(CD_SELF, "onWriteDone", MethodTypeDesc.of(ConstantDescs.CD_void));
                        }
                        b.with(e);
                    }));
                    return;
                }
            }
            cb.with(el);
        };
        return FastTransform.classFile(loader).transformClass(m, ct);
    }
}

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
import java.util.function.Consumer;

/**
 * regionJobLeakFix (audit M-03): in single player IsoRegionWorker.thread_run_batched_jobs saves a JobChunkUpdate to disk and
 * never hands it back to RegionJobManager, so every region update leaks a 64 KB buffer. The call to saveChunksToDisk() gets
 * the receiver duplicated before it, and the result's pop is followed by a call here; a server keeps the job for jobOutgoingQueue.
 */
public final class RegionLeakFixes {
    private RegionLeakFixes() {}

    static final String CLS = "zombie/iso/areas/isoregion/IsoRegionWorker";
    static final String SAVE_OWNER = "zombie/iso/areas/isoregion/jobs/JobChunkUpdate";
    static final String METHOD = "thread_run_batched_jobs";

    /** Test seam: where a released job goes (default: the engine's pool). */
    static volatile Consumer<Object> pool = j -> zombie.iso.areas.isoregion.jobs.RegionJobManager.release((zombie.iso.areas.isoregion.jobs.RegionJob) j);
    /** Test seam: the server flag. */
    static volatile java.util.function.BooleanSupplier server = () -> zombie.network.GameServer.server;

    /** Advice-inlined call from the rewritten class: public. */
    public static void releaseIfSinglePlayer(Object chunkJob) {
        try {
            if (chunkJob == null || server.getAsBoolean()) return;
            pool.accept(chunkJob);
        } catch (Throwable t) { Log.say("regionJobLeakFix: " + t); }
    }

    private static boolean isSave(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals(SAVE_OWNER) && i.name().equalsString("saveChunksToDisk") && i.type().equalsString("()Z");
    }

    /** Null when the anchor (one save call, popped at once) is not there, so a changed game runs stock. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        var mm = m == null ? null : Rewrites.method(m, METHOD, "()V");
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("RegionLeakFixes.rewrite: mm == null || mm.code().isEmpty()");
        var els = mm.code().get().elementList();
        int n = 0;
        for (int i = 0; i < els.size(); i++) {
            if (!isSave(els.get(i))) continue;
            n++;
            if (i + 1 >= els.size() || !(els.get(i + 1) instanceof java.lang.classfile.Instruction nx) || nx.opcode() != Opcode.POP) return pzbutter.Miss.because("RegionLeakFixes.rewrite: i + 1 >= els.size() || !(els.get(i + 1) instanceof java.lang.classfile.Instruction nx) || ");
        }
        if (n != 1) return pzbutter.Miss.because("RegionLeakFixes.rewrite: n != 1");
        for (var e : els) if (e instanceof InvokeInstruction i && i.name().equalsString("releaseIfSinglePlayer")) return pzbutter.Miss.because("RegionLeakFixes.rewrite: for (var e : els) if (e instanceof InvokeInstruction i && i.name().equalsString(\"releaseIf");   // already rewritten
        ClassDesc me = ClassDesc.of("pzbutter.RegionLeakFixes");
        CodeTransform ct = new CodeTransform() {
            boolean swallow;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (swallow) {
                    swallow = false;
                    cb.pop().invokestatic(me, "releaseIfSinglePlayer", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
                    return;
                }
                if (isSave(e)) { cb.dup(); cb.with(e); swallow = true; return; }
                cb.with(e);
            }
        };
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString(METHOD) && x.methodType().equalsString("()V"), ct);
    }

    static void resetForTest() {
        pool = j -> zombie.iso.areas.isoregion.jobs.RegionJobManager.release((zombie.iso.areas.isoregion.jobs.RegionJob) j);
        server = () -> zombie.network.GameServer.server;
    }
}

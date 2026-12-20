package pzbutter;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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

/**
 * regionWorkerFast (audit S-08): IsoRegionWorker reads and writes RegionHeader.bin through a DataInputStream /
 * DataOutputStream straight on a file stream, which is one system call per byte (four per int, tens of thousands for a
 * big map), and its stop() waits for the worker with an empty while(isAlive()) loop that burns a core. The two stream
 * constructors get a buffered stream as their argument (same bytes in the file), and the isAlive() in that loop waits
 * up to 50 ms inside Thread.join instead of spinning. The audit's O(1) chunk sets are not done (quadratic only at load).
 */
public final class RegionWorkerFast {
    private RegionWorkerFast() {}

    static final String CLS = "zombie/iso/areas/isoregion/IsoRegionWorker";

    public static InputStream bufIn(InputStream in) { return in instanceof BufferedInputStream ? in : new BufferedInputStream(in, 65536); }

    public static OutputStream bufOut(OutputStream out) { return out instanceof BufferedOutputStream ? out : new BufferedOutputStream(out, 65536); }

    /** Thread.isAlive for the stop() loop: waits up to 50 ms for the thread to end, so the loop sleeps. An interrupt falls back to the plain check. */
    public static boolean alive(Thread t) {
        if (!t.isAlive()) return false;
        try { t.join(50L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return t.isAlive();
    }

    private static boolean isIn(CodeElement e) { return init(e, "java/io/DataInputStream", "(Ljava/io/InputStream;)V"); }
    private static boolean isOut(CodeElement e) { return init(e, "java/io/DataOutputStream", "(Ljava/io/OutputStream;)V"); }
    private static boolean init(CodeElement e, String owner, String desc) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESPECIAL && i.owner().asInternalName().equals(owner)
            && i.name().equalsString("<init>") && i.type().equalsString(desc);
    }
    private static boolean isAlive(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL && i.owner().asInternalName().equals("java/lang/Thread")
            && i.name().equalsString("isAlive");
    }

    /** Null unless the class has exactly one of each anchor, so a changed game runs stock. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(bytes);
        if (!m.thisClass().asInternalName().equals(CLS)) return null;
        int in = 0, out = 0, alive = 0;
        for (var mm : m.methods()) if (mm.code().isPresent()) for (var e : mm.code().get().elementList()) {
            if (isIn(e)) in++; else if (isOut(e)) out++; else if (isAlive(e)) alive++;
        }
        if (in != 1 || out != 1 || alive != 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.RegionWorkerFast");
        ClassDesc ins = ClassDesc.of("java.io.InputStream"), outs = ClassDesc.of("java.io.OutputStream");
        CodeTransform ct = (cb, e) -> {
            if (isIn(e)) cb.invokestatic(me, "bufIn", MethodTypeDesc.of(ins, ins)).with(e);
            else if (isOut(e)) cb.invokestatic(me, "bufOut", MethodTypeDesc.of(outs, outs)).with(e);
            else if (isAlive(e)) cb.invokestatic(me, "alive", MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.lang.Thread")));
            else cb.with(e);
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
    }
}

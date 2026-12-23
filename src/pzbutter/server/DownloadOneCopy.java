package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;

/**
 * downloadOneCopy (audit N-03): the map download thread writes each packet into one buffer and copies it into a second one that the network
 * library can read. With the key on the first buffer is of the readable kind and is sent itself. The library takes its own copy before the
 * call returns: the game fills the second buffer again right after it.
 */
@On(Threads.Kind.ANY)
public final class DownloadOneCopy {
    private DownloadOneCopy() {}

    static final String CLS = DownloadDedupe.CLS, BUF = "java/nio/ByteBuffer";

    /** In place of ByteBuffer.allocate: big-endian like it. Public: the rewritten class calls it. */
    public static ByteBuffer buffer(int bytes) { return ByteBuffer.allocateDirect(bytes); }

    private static boolean call(CodeElement e, String name, String desc) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(BUF) && i.name().equalsString(name) && i.type().equalsString(desc);
    }

    private static boolean allocate(CodeElement e) { return call(e, "allocate", "(I)L" + BUF + ";"); }
    private static boolean put(CodeElement e) { return call(e, "put", "(L" + BUF + ";)L" + BUF + ";"); }
    private static boolean flip(CodeElement e) { return call(e, "flip", "()L" + BUF + ";"); }
    private static boolean second(CodeElement e) { return e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("sb"); }

    /** Null unless the constructor allocates one buffer and sendPacket is flip, put, flip, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("DownloadOneCopy.rewrite: m == null");
        int allocated = 0;
        StringBuilder shape = new StringBuilder();
        for (var mm : m.methods()) if (mm.code().isPresent()) {
            boolean init = mm.methodName().equalsString("<init>"), send = mm.methodName().equalsString("sendPacket");
            for (var e : mm.code().get().elementList()) {
                if (init && allocate(e)) allocated++;
                if (send) shape.append(put(e) ? "P" : flip(e) ? "F" : second(e) ? "s" : "");
            }
        }
        if (allocated != 1 || !shape.toString().equals("FsPsFss")) return Miss.because("DownloadOneCopy.rewrite: another shape");
        ClassDesc me = ClassDesc.of("pzbutter.DownloadOneCopy"), self = ClassDesc.ofInternalName(CLS), buf = ClassDesc.ofInternalName(BUF);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>") || x.methodName().equalsString("sendPacket"), new CodeTransform() {
            private int flips;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (allocate(e)) cb.invokestatic(me, "buffer", MethodTypeDesc.of(buf, ConstantDescs.CD_int));
                else if (second(e)) cb.getfield(self, "bb", buf);
                else if (put(e)) cb.pop();                       // the buffer itself stays as put's answer
                else if (flip(e) && ++flips == 2) return;        // flipped once is ready to send
                else cb.with(e);
            }
        });
    }
}

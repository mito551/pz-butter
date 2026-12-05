package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
/** Rewrites every Thread.sleep(J)V inside WorldStreamer.threadLoop to StreamWake.sleep(J)V and calls StreamWake.loopStart() at its entry; nothing else changes. */
final class WakeTransform extends ClassTransformer {
    private static final ClassDesc STREAMWAKE = ClassDesc.of("pzbutter.StreamWake");
    private static final MethodTypeDesc SLEEP = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_long);
    private static final MethodTypeDesc LOOP = MethodTypeDesc.of(ConstantDescs.CD_void);

    WakeTransform() { super("zombie/iso/WorldStreamer", "wakeTransform"); }

    @Override byte[] rewrite(byte[] bytes, ClassLoader loader) { return transform(bytes, loader); }

    @Override void state(boolean ok, String reason) { StreamWake.transformState = ok; StreamWake.transformReason = reason; }

    @Override String notFound() { return "threadLoop not found"; }

    static byte[] transform(byte[] classFile) {
        return transform(classFile, ClassLoader.getSystemClassLoader());
    }

    static byte[] transform(byte[] classFile, ClassLoader loader) {
        ClassFile cf0 = ClassFile.of();
        ClassModel m = cf0.parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/WorldStreamer")) return null;

        ClassFile cf = WorkerTransform.classFile(loader);
        java.util.function.Predicate<MethodModel> methodPred = mm ->
            mm.methodName().equalsString("threadLoop") && mm.methodType().equalsString("()V");
        if (m.methods().stream().noneMatch(methodPred)) return null;
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(STREAMWAKE, "loopStart", LOOP); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction inv
                        && inv.opcode() == Opcode.INVOKESTATIC
                        && inv.owner().asInternalName().equals("java/lang/Thread")
                        && inv.name().stringValue().equals("sleep")
                        && inv.type().stringValue().equals("(J)V")) {
                    cb.invokestatic(STREAMWAKE, "sleep", SLEEP);
                } else {
                    cb.with(e);
                }
            }
        };
        return cf.transformClass(m, ClassTransform.transformingMethodBodies(methodPred, ct));
    }
}
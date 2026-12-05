package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** Rewrites the two bipush 16 in-flight limits in FileSystemImpl.updateAsyncTransactions to FileKnobs.inflight(); nothing else changes. */
final class FileTransform extends ClassTransformer {
    private static final ClassDesc FILEKNOBS = ClassDesc.of("pzbutter.FileKnobs");
    private static final MethodTypeDesc INFLIGHT = MethodTypeDesc.of(ConstantDescs.CD_int);

    static volatile boolean transformState = false;
    static volatile String transformReason = "";

    FileTransform() { super("zombie/fileSystem/FileSystemImpl", "fileTransform"); }

    @Override byte[] rewrite(byte[] bytes, ClassLoader loader) { return transform(bytes, loader); }

    @Override void state(boolean ok, String reason) { transformState = ok; transformReason = reason; }

    @Override String notFound() { return "updateAsyncTransactions not found"; }

    @Override String successLine(byte[] out, Class<?> redefining) {
        return "fileTransform: FileSystemImpl " + (out != null ? "rewritten" : "untouched: " + transformReason) + (redefining != null ? " (retransform)" : " (load)");
    }

    /** The bipush 16 sites in the method (stock 42.21: 7 = Math.min(inProgress.size(), 16), 288 = 16 - inProgress.size()). */
    static int sites(MethodModel mm) {
        int[] n = {0};
        mm.code().ifPresent(c -> { for (var e : c)
            if (e instanceof ConstantInstruction ci && ci.opcode() == Opcode.BIPUSH && ci.constantValue() instanceof Integer i && i == 16) n[0]++; });
        return n[0];
    }

    static byte[] transform(byte[] classFile) {
        return transform(classFile, ClassLoader.getSystemClassLoader());
    }

    static byte[] transform(byte[] classFile, ClassLoader loader) {
        ClassFile cf0 = ClassFile.of();
        ClassModel m = cf0.parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/fileSystem/FileSystemImpl")) return null;

        java.util.function.Predicate<MethodModel> methodPred = mm ->
            mm.methodName().equalsString("updateAsyncTransactions") && mm.methodType().equalsString("()V");
        var target = m.methods().stream().filter(methodPred).findFirst();
        if (target.isEmpty()) return null;
        int sites = sites(target.get());
        if (sites != 2) {   // a game update moved the limit: rewrite nothing
            transformState = false;
            transformReason = sites + " in-flight constants in updateAsyncTransactions, expected 2";
            return null;
        }
        CodeTransform ct = new CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (e instanceof ConstantInstruction ci
                        && ci.opcode() == Opcode.BIPUSH
                        && ci.constantValue() instanceof Integer i
                        && i == 16) {
                    cb.invokestatic(FILEKNOBS, "inflight", INFLIGHT);
                } else {
                    cb.with(e);
                }
            }
        };
        transformState = true;
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(methodPred, ct));
    }
}

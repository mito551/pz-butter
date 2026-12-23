package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;

/**
 * shaderResetFast (audit R-14, reset half): ShaderBufferData.Reset(list) ignores its argument and resets every parameter, so each
 * ResetUniforms / ResetInstanced call resets the other group too. With the key on it resets the list it is given. InstancedBuffer's
 * push paths reset and copy a group right before pushing it, so what reaches the GPU is the same.
 */
@On(Threads.Kind.ANY)
public final class ShaderResetFast {
    private ShaderResetFast() {}

    static final String CLS = "zombie/core/rendering/ShaderBufferData";

    private static boolean isAll(CodeElement e) { return e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("parameterList"); }

    /** Null unless Reset(List) reads parameterList exactly once, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return null;
        int found = 0;
        for (var mm : m.methods()) if (isReset(mm.methodName().stringValue(), mm.methodType().stringValue()) && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (isAll(e)) found++;
        if (found != 1) return null;
        return Rewrites.apply(m, loader, x -> isReset(x.methodName().stringValue(), x.methodType().stringValue()), (cb, e) -> {
            if (isAll(e)) cb.pop().aload(1); else cb.with(e);
        });
    }

    private static boolean isReset(String name, String type) { return name.equals("Reset") && type.equals("(Ljava/util/List;)V"); }
}

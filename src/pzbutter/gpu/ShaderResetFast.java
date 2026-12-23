package pzbutter;

import java.lang.classfile.Opcode;

/**
 * shaderResetFast (audit R-14, reset half): ShaderBufferData.Reset(list) ignores its argument and resets every parameter, so each
 * ResetUniforms / ResetInstanced call resets the other group too. With the key on it resets the list it is given. InstancedBuffer's
 * push paths reset and copy a group right before pushing it, so what reaches the GPU is the same.
 */
@On(Threads.Kind.ANY)
public final class ShaderResetFast {
    private ShaderResetFast() {}

    static final String CLS = "zombie/core/rendering/ShaderBufferData";

    /** Null unless Reset(List) reads parameterList exactly once, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, CLS, "Reset(Ljava/util/List;)V", Edit.at(1, Edit.field(Opcode.GETFIELD, null, "parameterList"), (cb, _, _) -> cb.pop().aload(1)));
    }
}

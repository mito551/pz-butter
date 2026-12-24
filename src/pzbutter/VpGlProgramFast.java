package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Viewpoint tells a shader some 20 to 40 times a frame which texture unit one of its samplers reads, almost always the one it reads already: two lookups
 * by name and an OpenGL call each time. Its other whole numbers go through Uniforms.setInt, which sends only what changed; now samplers do too. The
 * program is made current as before, since callers rely on it.
 * {@link VpUniformsKept} reads the units kept this way. Off: {@code overrides=-vp.glProgramFast}.
 */
final class VpGlProgramFast {
    private VpGlProgramFast() {}

    static final String CLS = "viewpoint/platform/GlProgram";

    /** glUniform1i(location(name), unit); values.forget(location(name)) becomes values.setInt(location(name), unit). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("VpGlProgramFast: not " + CLS);
        var code = VpSteps.code(m, "sampler");
        int send = VpSteps.find(code, 0, Edit.call("org/lwjgl/opengl/GL20", "glUniform1i", null)), use = VpSteps.find(code, 0, Edit.call("org/lwjgl/opengl/GL20", "glUseProgram", null));
        if (use < 0 || send != use + 5 || code.size() != send + 8 || VpSteps.find(code, use + 1, Opcode.ALOAD_0, Opcode.ALOAD_1, Opcode.INVOKEVIRTUAL, Opcode.ILOAD_2, Opcode.INVOKESTATIC, Opcode.ALOAD_0, Opcode.GETFIELD, Opcode.ALOAD_0, Opcode.ALOAD_1, Opcode.INVOKEVIRTUAL, Opcode.INVOKEVIRTUAL, Opcode.RETURN) != use + 1
            || !Edit.call("viewpoint/platform/Uniforms", "forget", null).test().test(code.get(send + 6))) return Miss.because("VpGlProgramFast: another shape of sampler");
        var uniforms = ClassDesc.of("viewpoint.platform.Uniforms");
        return VpSteps.apply(m, loader, "sampler", () -> (cb, n) -> {
            if (n == use + 1) cb.aload(0).getfield(ClassDesc.ofInternalName(CLS), "values", uniforms);
            if (n == send) cb.invokevirtual(uniforms, "setInt", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));
            return n < send || n == send + 7;
        });
    }
}

package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

/**
 * Viewpoint's model passes: whether a model throws a shadow is asked before its distance is worked out, the sixteen samplers of a pass are let go with one
 * call instead of sixteen (six to ten passes a frame), and runs of models with the same vertex layout bind it once.
 * Held (off): {@code -Dpzbutter.vp.modelPassFast=true} or {@code overrides=+vp.modelPassFast}.
 */
public final class VpModelPassFast {
    private VpModelPassFast() {}

    static final String PASS = "viewpoint/render/ModelPass", BATCHES = "viewpoint/render/ModelBatches";

    public static boolean casts(int flags, float x, float z, float min, float max) {
        if ((flags & 2) == 0 || max < 0f) return false;
        float d2 = x * x + z * z;
        return d2 <= max * max && (min <= 0f || d2 >= min * min);
    }

    /** OpenGL, for the tests to swap. */
    interface Driver { boolean many(); void none(int first, int count); void none(int unit); void layout(int vao); void instances(int binding, int buffer, long offset, int stride); }
    static Driver driver = new Driver() {
        private int manyCached; // 0 unknown, 1 no, 2 yes
        @Override public boolean many() {
            int c = manyCached;
            if (c == 0) manyCached = c = GL.getCapabilities().glBindSamplers != 0 ? 2 : 1;
            return c == 2;
        }
        @Override public void none(int first, int count) { GL44.nglBindSamplers(first, count, 0); }
        @Override public void none(int unit) { GL33.glBindSampler(unit, 0); }
        @Override public void layout(int vao) { GL30.glBindVertexArray(vao); }
        @Override public void instances(int binding, int buffer, long offset, int stride) { GL43.glBindVertexBuffer(binding, buffer, offset, stride); }
    };

    /** No sampler on these units. */
    public static void unbind(int first, int count) {
        if (driver.many()) driver.none(first, count);
        else for (int i = 0; i < count; i++) driver.none(first + i);
    }

    private static int layout = -1;   // render thread, within one issue()
    private static boolean same;

    public static void issuing() { layout = -1; }

    public static void layout(int vao) {
        same = vao == layout;
        layout = vao;
        if (!same) driver.layout(vao);
    }

    /** The instances' buffer is the same for a whole issue(), and the layout remembers it. */
    public static void instances(int binding, int buffer, long offset, int stride) { if (!same) driver.instances(binding, buffer, offset, stride); }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.VpModelPassFast"), I = ConstantDescs.CD_int, F = ConstantDescs.CD_float, V = ConstantDescs.CD_void;

    static byte[] rewritePass(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, PASS);
        if (m == null) return Miss.because("VpModelPassFast: not " + PASS);
        var casts = VpSteps.code(m, "casts");
        var end = VpSteps.code(m, "end");
        int loop = VpSteps.find(end, 0, Opcode.ICONST_0, Opcode.ISTORE_1, Opcode.ILOAD_1, Opcode.BIPUSH, Opcode.IF_ICMPGE, Opcode.BIPUSH, Opcode.ILOAD_1, Opcode.IADD, Opcode.ICONST_0, Opcode.INVOKESTATIC, Opcode.IINC, Opcode.GOTO);
        if (VpSteps.find(casts, 0, Edit.call("java/lang/Math", "sqrt", null)) < 0 || VpSteps.find(casts, 0, Edit.field(Opcode.GETFIELD, "viewpoint/render/ModelDraws", "flags")) < 0 || VpSteps.find(casts, 0, Edit.constant(68)) != 1 || VpSteps.find(casts, 0, Edit.constant(24)) != 3
            || loop < 0 || !Edit.constant(16).test().test(end.get(loop + 3)) || !Edit.constant(64).test().test(end.get(loop + 5)) || !Edit.call("org/lwjgl/opengl/GL33", "glBindSampler", null).test().test(end.get(loop + 9)))
            return Miss.because("VpModelPassFast: another shape of casts or end");
        var draws = ClassDesc.of("viewpoint.render.ModelDraws");
        byte[] out = FastTransform.replaceBody(m, loader, "casts", "(Lviewpoint/render/ModelDraws;IFF)Z", cb -> cb.aload(0).getfield(draws, "flags", I.arrayType()).iload(1).iaload()
            .aload(0).getfield(draws, "values", F.arrayType()).iload(1).bipush(68).imul().bipush(24).iadd().faload().aload(0).getfield(draws, "values", F.arrayType()).iload(1).bipush(68).imul().bipush(26).iadd().faload()
            .fload(2).fload(3).invokestatic(SELF, "casts", MethodTypeDesc.of(ConstantDescs.CD_boolean, I, F, F, F, F)).ireturn());
        if (out == null) return Miss.because("VpModelPassFast: no casts");
        return VpSteps.apply(Rewrites.parseAs(out, PASS), loader, "end", () -> (cb, n) -> {
            if (n == loop) cb.bipush(64).bipush(16).invokestatic(SELF, "unbind", MethodTypeDesc.of(V, I, I));
            return n < loop || n >= loop + 12;
        });
    }

    static byte[] rewriteBatches(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, BATCHES, "issue", Edit.start(cb -> cb.invokestatic(SELF, "issuing", ConstantDescs.MTD_void)),
            Edit.at(2, Edit.call("org/lwjgl/opengl/GL30", "glBindVertexArray", null), (cb, e, n) -> { if (n == 0) cb.invokestatic(SELF, "layout", MethodTypeDesc.of(V, I)); else cb.with(e); }),   // the second lets go of it
            Edit.at(1, Edit.call("org/lwjgl/opengl/GL43", "glBindVertexBuffer", null), (cb, e, n) -> cb.invokestatic(SELF, "instances", MethodTypeDesc.of(V, I, I, ConstantDescs.CD_long, I))));
    }
}

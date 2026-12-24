package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import org.joml.Matrix4f;

/**
 * For the sun's shadow maps Viewpoint turns the eight corners of every listed chunk level into the light's view and takes the least and the most.
 * Each coordinate there is a sum of three products, and each product is least at one of its two ends: the least sum is the sum of the least
 * products, added in the same order, to the last bit.
 * Held (off): {@code -Dpzbutter.vp.drawListFast=true} or {@code overrides=+vp.drawListFast}.
 */
public final class VpDrawList {
    private VpDrawList() {}

    static final String CLS = "viewpoint/world/DrawList";

    public static void footprint(float[] out, int at, float x0, float x1, float z0, float z1, float y0, float y1, Matrix4f light) {
        side(out, at, light.m00(), light.m10(), light.m20(), x0, x1, y0, y1, z0, z1);
        side(out, at + 2, light.m01(), light.m11(), light.m21(), x0, x1, y0, y1, z0, z1);
    }

    private static void side(float[] out, int at, float mx, float my, float mz, float x0, float x1, float y0, float y1, float z0, float z1) {
        float ax = mx * x0, bx = mx * x1, ay = my * y0, by = my * y1, az = mz * z0, bz = mz * z1;
        out[at] = Math.min(ax, bx) + Math.min(ay, by) + Math.min(az, bz);
        out[at + 1] = Math.max(ax, bx) + Math.max(ay, by) + Math.max(az, bz);
    }

    /** candidate(...): slots 18 to 21 the sides, 23 and 24 the floor and the ceiling; from the first MAX_VALUE to the last store into candFoot. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("VpDrawList: not " + CLS);
        var code = VpSteps.code(m, "candidate");
        int from = VpSteps.find(code, 0, Edit.constant(Float.MAX_VALUE)), last = -1;
        int foot = VpSteps.find(code, from, Edit.field(Opcode.GETSTATIC, CLS, "candFoot"));
        for (int i = foot; i >= 0; i = VpSteps.find(code, i + 1, Opcode.FASTORE)) last = i;
        if (from < 1 || foot < from || last < foot || VpSteps.find(code, last + 1, Edit.field(Opcode.PUTSTATIC, CLS, "candidates")) != last + 4 || code.get(from + 1).opcode() != Opcode.FSTORE
            || VpSteps.code(m, "candidate").subList(from, last).stream().filter(Edit.call("org/joml/Matrix4f", "m21", null).test()).count() != 1) return Miss.because("VpDrawList: another shape of candidate");
        var f = ConstantDescs.CD_float;
        var self = ClassDesc.ofInternalName(CLS);
        var matrix = ClassDesc.of("org.joml.Matrix4f");
        int end = last;
        return VpSteps.apply(m, loader, "candidate", () -> (cb, n) -> {
            if (n == from) cb.getstatic(self, "candFoot", f.arrayType()).getstatic(self, "candidates", ConstantDescs.CD_int).iconst_4().imul()
                .fload(18).fload(19).fload(20).fload(21).fload(23).fload(24).getstatic(self, "lightView", matrix)
                .invokestatic(ClassDesc.of("pzbutter.VpDrawList"), "footprint", MethodTypeDesc.of(ConstantDescs.CD_void, f.arrayType(), ConstantDescs.CD_int, f, f, f, f, f, f, matrix));
            return n < from || n > end;
        });
    }
}

package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;

/**
 * Viewpoint's Meshes.draw goes over all chunk meshes four times a pass: once to count, then once for each of three distances (12 and 32 squares), asking
 * every time whether the mesh is drawn and how far away it is. Here the first round notes each drawn mesh under its distance, in the same order, and
 * the three rounds take their own list.
 * Held (off): {@code -Dpzbutter.vp.meshesFast=true} or {@code overrides=+vp.meshesFast}.
 */
public final class VpMeshesFast {
    private VpMeshesFast() {}

    static final String CLS = "viewpoint/render/Meshes";
    private static final String DRAW = "draw(Lviewpoint/render/SceneData;Lviewpoint/platform/GlProgram;BIZZ)V";

    // render thread
    private static final int[][] list = new int[3][512];
    private static final int[] size = new int[3];
    private static int band, at;

    /** The first float whose root, rounded to a float, is above 12 or 32: (float) sqrt(nextUp(1024)) is still 32. */
    private static final float NEAR = Math.nextUp(144f), MIDDLE = Math.nextUp(Math.nextUp(1024f));

    /** 0 up to 12 squares, 1 up to 32, 2 beyond; 3 for a place that is no number, which no round takes. */
    public static int bandOf(float dx, float dz) {
        float d2 = dx * dx + dz * dz;
        return d2 < NEAR ? 0 : d2 < MIDDLE ? 1 : d2 <= Float.MAX_VALUE ? 2 : 3;
    }

    public static void begin() { size[0] = size[1] = size[2] = 0; }

    /** The first round asked whether mesh i is drawn. */
    public static boolean note(boolean drawn, int i, float[] offsets) {
        if (drawn) {
            int b = bandOf(offsets[i * 3] - 4f, offsets[i * 3 + 2] - 4f);
            if (b < 3) {
                if (size[b] == list[b].length) list[b] = Arrays.copyOf(list[b], size[b] * 2);
                list[b][size[b]++] = i;
            }
        }
        return drawn;
    }

    public static int first(int b) { band = b; at = 0; return next(); }

    /** Past the end: a number no mesh has, so the loop's own test ends it. */
    public static int next() { return at < size[band] ? list[band][at++] : Integer.MAX_VALUE; }

    /** Slots: 7 the first round's mesh, 8 the band, 11 its mesh. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("VpMeshesFast: not " + CLS);
        var code = VpSteps.code(m, DRAW);
        var drawn = Edit.call(CLS, "drawn", null);
        int one = VpSteps.find(code, 0, drawn), two = VpSteps.find(code, one + 1, drawn), collect = VpSteps.find(code, two, Edit.call(CLS, "collect", null));
        var init = VpSteps.code(m, "<clinit>");
        if (one < 0 || two < one + 10 || collect < two || VpSteps.find(code, two + 1, drawn) >= 0 || VpSteps.find(code, 0, Edit.call("java/lang/Math", "sqrt", null)) < two
            || VpSteps.find(code, two - 10, Opcode.ICONST_0, Opcode.ISTORE, Opcode.ILOAD, Opcode.ALOAD_0, Opcode.GETFIELD, Opcode.IF_ICMPGE, Opcode.ALOAD_0, Opcode.ILOAD) != two - 10
            || VpSteps.find(code, collect, Opcode.INVOKESTATIC, Opcode.IINC, Opcode.GOTO) != collect || VpSteps.find(init, 0, Edit.constant(12f)) < 0 || VpSteps.find(init, 0, Edit.constant(32f)) < 0)
            return Miss.because("VpMeshesFast: another shape of draw");
        var self = ClassDesc.of("pzbutter.VpMeshesFast");
        var i = ConstantDescs.CD_int; var z = ConstantDescs.CD_boolean; var f = ConstantDescs.CD_float.arrayType();
        return VpSteps.apply(m, loader, DRAW, () -> (cb, n) -> {
            if (n == 0) cb.invokestatic(self, "begin", ConstantDescs.MTD_void);
            if (n == one + 1) cb.iload(7).aload(0).getfield(ClassDesc.of("viewpoint.render.SceneData"), "meshOffsets", f).invokestatic(self, "note", MethodTypeDesc.of(z, z, i, f));
            if (n == two - 10) { cb.iload(8).invokestatic(self, "first", MethodTypeDesc.of(i, i)); return false; }
            if (n == collect + 1) { cb.invokestatic(self, "next", MethodTypeDesc.of(i)).istore(11); return false; }
            return n < two - 4 || n >= collect - 3;   // between them: is it drawn, and how far away
        });
    }
}

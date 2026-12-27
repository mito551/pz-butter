package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import zombie.core.textures.Texture;

/**
 * Viewpoint's wall blood: the rings of chunks around the camera are walked along their edge only (same order), a chunk level without blood gets its
 * two arrays (500 bytes) with its first splat, and the fading that begins 30 squares away takes no root before that.
 * Held (off): {@code -Dpzbutter.vp.bloodFast=true} or {@code overrides=+vp.bloodFast}.
 */
public final class VpBloodFast {
    private VpBloodFast() {}

    static final String CLS = "viewpoint/world/Blood", LEVEL = CLS + "$Level";
    private static final float[] NO_VALUES = {};
    private static final Texture[] NO_TEXTURES = {};
    /** Blood's own code can fill empty arrays. */
    private static boolean lazy;

    /** The x after this one in the ring's row: all of them in its first and last row, else only its two ends. */
    public static int next(int x, int middle, int dy, int ring) { return Math.abs(dy) == ring || x != middle - ring ? x + 1 : middle + ring; }

    public static void begin() { lazy = true; }

    public static float[] values() { return lazy ? NO_VALUES : new float[100]; }

    public static Texture[] textures() { return lazy ? NO_TEXTURES : new Texture[4]; }

    public static float[] grown(float[] a, int n) { return Arrays.copyOf(a, Math.max(n, 100)); }

    public static Object[] grown(Object[] a, int n) { return Arrays.copyOf(a, Math.max(n, 4)); }

    /** min(1, (40 - root) / 10) is 1 up to 30 squares. */
    public static double root(double square) { return square <= 900 ? 30 : Math.sqrt(square); }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.VpBloodFast");

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var i = ConstantDescs.CD_int; var d = ConstantDescs.CD_double; var f = ConstantDescs.CD_float.arrayType(); var o = ConstantDescs.CD_Object.arrayType();
        // slots: 4 and 5 the middle, 7 the ring, 8 and 9 the chunk's y and x
        bytes = Edit.in(bytes, loader, CLS, "snapshot", Edit.start(cb -> cb.invokestatic(SELF, "begin", ConstantDescs.MTD_void)),
            Edit.at(1, new Edit.Spot("x + 1", e -> e instanceof java.lang.classfile.instruction.IncrementInstruction c && c.slot() == 9 && c.constant() == 1),
                (cb, e, n) -> cb.iload(9).iload(4).iload(8).iload(5).isub().iload(7).invokestatic(SELF, "next", MethodTypeDesc.of(i, i, i, i, i)).istore(9)));
        bytes = Edit.in(bytes, loader, CLS, "add", Edit.at(1, Edit.call("java/util/Arrays", "copyOf", "([FI)[F"), (cb, e, n) -> cb.invokestatic(SELF, "grown", MethodTypeDesc.of(f, f, i))),
            Edit.at(1, Edit.call("java/util/Arrays", "copyOf", "([Ljava/lang/Object;I)[Ljava/lang/Object;"), (cb, e, n) -> cb.invokestatic(SELF, "grown", MethodTypeDesc.of(o, o, i))));
        return Edit.in(bytes, loader, CLS, "list", Edit.at(1, Edit.call("java/lang/Math", "sqrt", null), (cb, e, n) -> cb.invokestatic(SELF, "root", MethodTypeDesc.of(d, d))));
    }

    static byte[] rewriteLevel(byte[] bytes, ClassLoader loader) {
        var texture = ClassDesc.of("zombie.core.textures.Texture").arrayType();
        return Edit.in(bytes, loader, LEVEL, "<init>", Edit.at(1, Edit.constant(100), (cb, e, n) -> {}), Edit.at(1, Edit.constant(4), (cb, e, n) -> {}),
            Edit.at(1, VpLightsFast.array(TypeKind.FLOAT), (cb, e, n) -> cb.invokestatic(SELF, "values", MethodTypeDesc.of(ConstantDescs.CD_float.arrayType()))),
            Edit.at(1, new Edit.Spot("new Texture array", e -> e instanceof java.lang.classfile.Instruction x && x.opcode() == Opcode.ANEWARRAY), (cb, e, n) -> cb.invokestatic(SELF, "textures", MethodTypeDesc.of(texture))));
    }
}

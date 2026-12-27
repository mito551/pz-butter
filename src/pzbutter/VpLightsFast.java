package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;

/**
 * Viewpoint's lamps, once a frame: sorted by distance through a comparator on boxed numbers, and eased with two new arrays. Here the distance and the
 * place go into one long each, which sorts the same way (equal distances keep their order), and the two arrays are the ones from two frames ago.
 * Held (off): {@code -Dpzbutter.vp.lightsFast=true} or {@code overrides=+vp.lightsFast}.
 */
public final class VpLightsFast {
    private VpLightsFast() {}

    static final String CLS = "viewpoint/light/Lights";

    private static long[] sorting = new long[512];
    private static Integer[] was = new Integer[512];

    /** Arrays.sort(order, from, to, by distance). Distances are 0 or more and no NaN: their bits then sort like the numbers. */
    public static void sort(Integer[] order, int from, int to, float[] distance) {
        if (to - from < 2) return;
        float prev = distance[order[from]];
        boolean sorted = true;
        for (int i = from + 1; i < to; i++) {
            float cur = distance[order[i]];
            if (cur < prev) { sorted = false; break; }
            prev = cur;
        }
        if (sorted) return;
        if (sorting.length < to) { sorting = new long[order.length]; was = new Integer[order.length]; }
        for (int i = from; i < to; i++) {
            Integer o = order[i];
            was[i] = o;
            sorting[i] = (long) Float.floatToRawIntBits(distance[o]) << 32 | i;
        }
        Arrays.sort(sorting, from, to);
        for (int i = from; i < to; i++) order[i] = was[(int) sorting[i]];
    }

    private static final long[][] keys = {{}, {}};
    private static final float[][] weights = {{}, {}};
    private static int key, weight;

    /** An array nobody reads any more: ease() keeps the last one it got. Every element is written before it is read. */
    public static long[] keys(int n) {
        key ^= 1;
        return keys[key].length == n ? keys[key] : (keys[key] = new long[n]);
    }

    public static float[] weights(int n) {
        weight ^= 1;
        return weights[weight].length == n ? weights[weight] : (weights[weight] = new float[n]);
    }

    /** The root of a distance the caller drops from 24 on: beyond, any number above that will do. */
    public static double root(double square) { return square >= 576 ? square : Math.sqrt(square); }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var self = ClassDesc.of("pzbutter.VpLightsFast");
        var i = ConstantDescs.CD_int; var f = ConstantDescs.CD_float.arrayType(); var l = ConstantDescs.CD_long.arrayType(); var d = ConstantDescs.CD_double;
        bytes = Edit.in(bytes, loader, CLS, "snapshot", Edit.at(1, new Edit.Spot("comparator", e -> e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction),
            (cb, e, n) -> cb.getstatic(ClassDesc.ofInternalName(CLS), "distance", f)),
            Edit.at(1, Edit.call("java/util/Arrays", "sort", "([Ljava/lang/Object;IILjava/util/Comparator;)V"),
                (cb, e, n) -> cb.invokestatic(self, "sort", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Integer.arrayType(), i, i, f))));
        bytes = Edit.in(bytes, loader, CLS, "ease", Edit.at(1, array(java.lang.classfile.TypeKind.LONG), (cb, e, n) -> cb.invokestatic(self, "keys", MethodTypeDesc.of(l, i))),
            Edit.at(1, array(java.lang.classfile.TypeKind.FLOAT), (cb, e, n) -> cb.invokestatic(self, "weights", MethodTypeDesc.of(f, i))));
        return Edit.in(bytes, loader, CLS, "distance", Edit.at(1, Edit.call("java/lang/Math", "sqrt", null), (cb, e, n) -> cb.invokestatic(self, "root", MethodTypeDesc.of(d, d))));
    }

    static Edit.Spot array(java.lang.classfile.TypeKind kind) {
        return new Edit.Spot("new " + kind + " array", e -> e instanceof java.lang.classfile.instruction.NewPrimitiveArrayInstruction a && a.typeKind() == kind);
    }
}

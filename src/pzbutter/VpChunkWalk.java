package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Viewpoint asks for every chunk level in reach whether it is in view: is the angle between the look and the level's middle at most the view's cone
 * plus the angle its size takes up. The arc cosine and arc sine are replaced by the cosine of that sum; where the two are too close to tell, the old
 * formula decides, so the answer is always the same. Also, the ground's height at ten places of a chunk is only looked up once the chunk is there.
 * Held (off): {@code -Dpzbutter.vp.chunkWalkFast=true} or {@code overrides=+vp.chunkWalkFast}.
 */
public final class VpChunkWalk {
    private VpChunkWalk() {}

    static final String CLS = "viewpoint/world/ChunkWalk";
    /** Far above the rounding of either side. */
    private static final double CLOSE = 1e-9;

    private static double cone = Double.NaN, cos, sin;   // main thread; the cone stays the same for a whole walk
    /** Test probes. */
    static int cones, asked;

    /** acos(c) <= coneRad + asin(s), for c in -1..1 and s in 0..1. */
    public static boolean within(double c, double coneRad, double s) {
        if (coneRad != cone) { cone = coneRad; cos = Math.cos(coneRad); sin = Math.sin(coneRad); cones++; }
        if (coneRad >= 0 && coneRad <= Math.PI) {
            if (s >= 0 && s <= 1) {
                double cs = cos, sn = sin;
                if (cs >= 0) {
                    double kLo = 1.0 - s * s;
                    double sinLo = sn * kLo + cs * s;
                    if (c > cs - sn * s + CLOSE && (sinLo > CLOSE || c > cs + CLOSE)) return true;
                    if (sinLo > CLOSE && c < cs * kLo - sn * s - CLOSE) return false;
                } else if (c > cs + CLOSE) {
                    return true;
                }
            }
            double k = Math.sqrt(1 - s * s), sinSum = sin * k + cos * s;
            if (sinSum < -CLOSE) return true;   // the sum is past half a turn
            double cosSum = cos * k - sin * s;
            if (sinSum > CLOSE && Math.abs(c - cosSum) > CLOSE) return c > cosSum;
        }
        asked++;
        return Math.acos(c) <= coneRad + Math.asin(s);
    }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var d = ConstantDescs.CD_double;
        bytes = Edit.in(bytes, loader, CLS, "inView", Edit.at(1, Edit.call("java/lang/Math", "acos", null), (cb, e, n) -> {}),
            Edit.at(1, Edit.call("java/lang/Math", "asin", null), (cb, e, n) -> cb.invokestatic(ClassDesc.of("pzbutter.VpChunkWalk"), "within", MethodTypeDesc.of(ConstantDescs.CD_boolean, d, d, d))),
            Edit.at(1, op(Opcode.DADD), (cb, e, n) -> {}), Edit.at(1, op(Opcode.DCMPG), (cb, e, n) -> {}),
            Edit.at(2, op(Opcode.IFGT), (cb, e, n) -> { if (n == 0) cb.with(e); else cb.ifeq(((java.lang.classfile.instruction.BranchInstruction) e).target()); }));
        return bytes == null ? null : chunkFirst(bytes, loader);
    }

    private static Edit.Spot op(Opcode op) { return new Edit.Spot(op.toString(), e -> e instanceof java.lang.classfile.Instruction i && i.opcode() == op); }

    /** visit: "chunk = ...; if (chunk == null || !chunk.loaded) return" goes before "lift = ...; liftRange()". */
    private static byte[] chunkFirst(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, CLS);
        var code = VpSteps.code(m, "visit");
        int d2 = VpSteps.find(code, 0, Edit.field(Opcode.PUTFIELD, CLS, "d2")), range = VpSteps.find(code, 0, Edit.call(CLS, "liftRange", null)), chunk = VpSteps.find(code, range, Edit.field(Opcode.PUTFIELD, CLS, "chunk"));
        int back = VpSteps.find(code, chunk, Opcode.ALOAD_0, Opcode.GETFIELD, Opcode.IFNULL, Opcode.ALOAD_0, Opcode.GETFIELD, Opcode.GETFIELD, Opcode.IFNE, Opcode.RETURN);
        if (d2 < 0 || range < d2 || chunk < range || back != chunk + 1 || VpSteps.find(code, 0, Edit.field(Opcode.GETFIELD, CLS, "chunk")) != back + 1) return Miss.because("VpChunkWalk: another shape of visit");
        return VpSteps.apply(m, loader, "visit", () -> (cb, n) -> {
            if (n == d2 + 1) {
                var none = cb.newLabel();
                var there = cb.newLabel();
                for (int i = range + 1; i < back + 2; i++) cb.with(code.get(i));
                cb.ifnull(none);
                for (int i = back + 3; i < back + 6; i++) cb.with(code.get(i));
                cb.ifne(there).labelBinding(none).return_().labelBinding(there);
            }
            return n <= range || n >= back + 8;
        });
    }
}

package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * G3 outline savings: prune outlines too far away to be noticed, skip silhouette passes whose every
 * candidate lies outside the frustum, and halve the outline target on weak GPUs. Render thread only.
 */
public final class VpOutlines {
    public static final AddonGate pruneGate = Addons.vpGap("outlinePrune");
    public static final AddonGate silhouetteGate = Addons.vpGap("silhouetteSkip");
    public static final AddonGate halfGate = Addons.vpGap("outlineHalf");

    private static VarHandle valuesField, flagsField, countField, outlinedField, drawsField, plainVp, eyeX, eyeY, eyeZ;
    private static MethodHandle matrixGet;      // Matrix4f.get(float[]), column-major
    private static final float[] M16 = new float[16];
    private static final float[] FRUSTUM = new float[24];

    private static final int STRIDE = 68, OUTLINE = 32, SPHERE = 24;
    private static int[] pruned = new int[64];  // index, raw alpha bits pairs
    private static int prunedN;
    private static float[] prunedValues;

    public static void bind() throws ReflectiveOperationException {
        if (valuesField != null) return;
        Class<?> md = AddonGate.cls("viewpoint.render.ModelDraws");
        MethodHandles.Lookup l = MethodHandles.privateLookupIn(md, MethodHandles.lookup());
        valuesField = l.findVarHandle(md, "values", float[].class);
        flagsField = l.findVarHandle(md, "flags", int[].class);
        countField = l.findVarHandle(md, "count", int.class);
        outlinedField = l.findVarHandle(md, "outlined", boolean.class);
        Class<?> mp = AddonGate.cls("viewpoint.render.ModelPass");
        drawsField = MethodHandles.privateLookupIn(mp, MethodHandles.lookup()).findVarHandle(mp, "draws", md);
        Class<?> fc = AddonGate.cls("viewpoint.render.FrameContext");
        MethodHandles.Lookup lf = MethodHandles.privateLookupIn(fc, MethodHandles.lookup());
        plainVp = lf.findVarHandle(fc, "plainViewProjection", Class.forName("org.joml.Matrix4f"));
        eyeX = lf.findVarHandle(fc, "eyeX", float.class);
        eyeY = lf.findVarHandle(fc, "eyeY", float.class);
        eyeZ = lf.findVarHandle(fc, "eyeZ", float.class);
        matrixGet = MethodHandles.lookup().unreflect(Class.forName("org.joml.Matrix4f").getMethod("get", float[].class));
    }

    /** True when the outline is far enough beyond the eye that pruning it cannot be noticed. */
    static boolean prune(float alpha, int flags, float distance, float radius, float q) {
        if (alpha <= 0 || (flags & 80) != 0 || distance <= 14) return false;
        float limit = radius < 0.55f ? 14 + 6 * q : radius < 1.15f ? 22 + 12 * q : 36 + 16 * q;
        return distance > limit;
    }

    /** Six normalized frustum planes (Gribb-Hartmann) from a column-major view-projection: ax+by+cz+d >= -r inside. */
    static float[] planes(float[] m) {
        float[] p = new float[24];
        fillPlanes(m, p);
        return p;
    }

    static void fillPlanes(float[] m, float[] p) {
        // rows of the column-major matrix: row0 = m[0,4,8,12], row1 = m[1,5,9,13], row2 = m[2,6,10,14], row3 = m[3,7,11,15]
        set(p, 0, m[3] + m[0], m[7] + m[4], m[11] + m[8], m[15] + m[12]);   // left
        set(p, 1, m[3] - m[0], m[7] - m[4], m[11] - m[8], m[15] - m[12]);   // right
        set(p, 2, m[3] + m[1], m[7] + m[5], m[11] + m[9], m[15] + m[13]);   // bottom
        set(p, 3, m[3] - m[1], m[7] - m[5], m[11] - m[9], m[15] - m[13]);   // top
        set(p, 4, m[3] + m[2], m[7] + m[6], m[11] + m[10], m[15] + m[14]);  // near
        set(p, 5, m[3] - m[2], m[7] - m[6], m[11] - m[10], m[15] - m[14]);  // far
    }

    private static void set(float[] p, int i, float a, float b, float c, float d) {
        float n = 1f / (float) Math.sqrt(a * a + b * b + c * c);
        p[i * 4] = a * n; p[i * 4 + 1] = b * n; p[i * 4 + 2] = c * n; p[i * 4 + 3] = d * n;
    }

    static boolean outside(float[] planes, float x, float y, float z, float r) {
        for (int i = 0; i < 6; i++) {
            int j = i * 4;
            if (planes[j] * x + planes[j + 1] * y + planes[j + 2] * z + planes[j + 3] < -r) return true;
        }
        return false;
    }

    /** Halve both sizes on the two weakest GPU tiers, never below 2. */
    static int[] half(int w, int h, int gpuTier) {
        if (gpuTier >= 2) return new int[]{w, h};
        return new int[]{w > 2 ? w >> 1 : w, h > 2 ? h >> 1 : h};
    }

    /** Enter of ModelPass.outlines: hide far outlines by negating their alpha. */
    public static void onOutlines(Object pass, Object fc) throws Throwable {
        if (!pruneGate.on) { prunedN = 0; prunedValues = null; return; }
        bind();
        Object draws = drawsField.get(pass);
        if (draws == null || !(boolean) outlinedField.get(draws)) { prunedN = 0; prunedValues = null; return; }
        float[] values = (float[]) valuesField.get(draws);
        int[] flags = (int[]) flagsField.get(draws);
        int count = (int) countField.get(draws);
        if (values == null || flags == null) { prunedN = 0; prunedValues = null; return; }
        float ex = (float) eyeX.get(fc), ey = (float) eyeY.get(fc), ez = (float) eyeZ.get(fc);
        float q = VpLadders.rcpuScale();
        float limSmall = 14f + 6f * q, limSmall2 = limSmall * limSmall;
        float limMid = 22f + 12f * q, limMid2 = limMid * limMid;
        float limBig = 36f + 16f * q, limBig2 = limBig * limBig;
        prunedN = 0;
        for (int i = 0; i < count; i++) {
            int base = i * STRIDE;
            float alpha = values[base + OUTLINE + 3];
            if (alpha <= 0f || (flags[i] & 80) != 0) continue;
            float dx = values[base + SPHERE] - ex, dy = values[base + SPHERE + 1] - ey, dz = values[base + SPHERE + 2] - ez;
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 <= 196f) continue;
            float radius = values[base + SPHERE + 3];
            float limit2 = radius < 0.55f ? limSmall2 : radius < 1.15f ? limMid2 : limBig2;
            if (d2 <= limit2) continue;
            if (prunedN * 2 + 2 > pruned.length) {
                int[] grown = new int[pruned.length * 2];
                System.arraycopy(pruned, 0, grown, 0, pruned.length);
                pruned = grown;
            }
            pruned[prunedN * 2] = i;
            pruned[prunedN * 2 + 1] = Float.floatToRawIntBits(alpha);
            prunedN++;
            values[base + OUTLINE + 3] = -alpha;
        }
        prunedValues = prunedN > 0 ? values : null;
    }

    /** Exit of ModelPass.outlines: restore the exact alpha bits, throwing exit included. */
    public static void afterOutlines() throws Throwable {
        if (prunedN == 0) return;
        float[] values = prunedValues;
        if (values == null) { prunedN = 0; return; }
        for (int k = 0; k < prunedN; k++) values[pruned[k * 2] * STRIDE + OUTLINE + 3] = Float.intBitsToFloat(pruned[k * 2 + 1]);
        prunedN = 0;
    }

    /** Enter of ModelPass.silhouettes: skip only when every candidate silhouette is outside the frustum. */
    public static boolean skipSilhouettes(Object fc, Object draws, int first, int end) throws Throwable {
        if (!silhouetteGate.on) return false;
        bind();
        if (fc == null || draws == null) return false;
        Object m = plainVp.get(fc);
        if (m == null) return false;
        matrixGet.invoke(m, M16);
        fillPlanes(M16, FRUSTUM);
        float[] values = (float[]) valuesField.get(draws);
        int[] flags = (int[]) flagsField.get(draws);
        if (values == null || flags == null) return false;
        boolean any = false;
        for (int i = first; i < end; i++) {
            if ((flags[i] & 1) == 0) continue;
            any = true;
            float r = Math.max(values[i * STRIDE + SPHERE + 3], 0.5f);
            if (!outside(FRUSTUM, values[i * STRIDE + SPHERE], values[i * STRIDE + SPHERE + 1], values[i * STRIDE + SPHERE + 2], r)) return false;
        }
        return any;
    }

    /** Enter of TargetOutline.ensure: the rewritten sizes, or null to keep the originals. */
    public static int[] onEnsure(int w, int h) {
        if (!halfGate.on) return null;
        return half(w, h, VpTiers.gpu());
    }
}

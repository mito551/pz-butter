package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import org.lwjgl.util.vector.Matrix4f;

/** Affine 3x4 matrices in float[]: rows (m00 m01 m02 m03)(m10..)(m20..) - as the game reads them. mul(a,b)=a*b. In LWJGL terms mul(l,r) here is mul(r,l). */
final class M {
    private M() {}

    static void put(Matrix4f m, float[] d, int o) { d[o] = m.m00; d[o + 1] = m.m01; d[o + 2] = m.m02; d[o + 3] = m.m03; d[o + 4] = m.m10; d[o + 5] = m.m11; d[o + 6] = m.m12; d[o + 7] = m.m13; d[o + 8] = m.m20; d[o + 9] = m.m21; d[o + 10] = m.m22; d[o + 11] = m.m23; }

    static void get(float[] d, int o, Matrix4f m) { m.m00 = d[o]; m.m01 = d[o + 1]; m.m02 = d[o + 2]; m.m03 = d[o + 3]; m.m10 = d[o + 4]; m.m11 = d[o + 5]; m.m12 = d[o + 6]; m.m13 = d[o + 7]; m.m20 = d[o + 8]; m.m21 = d[o + 9]; m.m22 = d[o + 10]; m.m23 = d[o + 11]; m.m30 = 0; m.m31 = 0; m.m32 = 0; m.m33 = 1; }

    static void mul(float[] a, int i, float[] b, int j, float[] d, int o) {
        float b0 = b[j], b1 = b[j + 1], b2 = b[j + 2], b3 = b[j + 3], b4 = b[j + 4], b5 = b[j + 5], b6 = b[j + 6], b7 = b[j + 7], b8 = b[j + 8], b9 = b[j + 9], ba = b[j + 10], bb = b[j + 11];
        float x = a[i], y = a[i + 1], z = a[i + 2], w = a[i + 3];
        float r0 = x * b0 + y * b4 + z * b8, r1 = x * b1 + y * b5 + z * b9, r2 = x * b2 + y * b6 + z * ba, r3 = x * b3 + y * b7 + z * bb + w; x = a[i + 4]; y = a[i + 5]; z = a[i + 6]; w = a[i + 7];
        float r4 = x * b0 + y * b4 + z * b8, r5 = x * b1 + y * b5 + z * b9, r6 = x * b2 + y * b6 + z * ba, r7 = x * b3 + y * b7 + z * bb + w; x = a[i + 8]; y = a[i + 9]; z = a[i + 10]; w = a[i + 11];
        d[o + 8] = x * b0 + y * b4 + z * b8; d[o + 9] = x * b1 + y * b5 + z * b9; d[o + 10] = x * b2 + y * b6 + z * ba; d[o + 11] = x * b3 + y * b7 + z * bb + w;
        d[o] = r0; d[o + 1] = r1; d[o + 2] = r2; d[o + 3] = r3; d[o + 4] = r4; d[o + 5] = r5; d[o + 6] = r6; d[o + 7] = r7;
    }

    static boolean inv(float[] a, int i, float[] d, int o) {
        float a0 = a[i], a1 = a[i + 1], a2 = a[i + 2], a4 = a[i + 4], a5 = a[i + 5], a6 = a[i + 6], a8 = a[i + 8], a9 = a[i + 9], aa = a[i + 10], x = a[i + 3], y = a[i + 7], z = a[i + 11];
        float c0 = a5 * aa - a6 * a9, c1 = a6 * a8 - a4 * aa, c2 = a4 * a9 - a5 * a8, t = a0 * c0 + a1 * c1 + a2 * c2;
        if (t == 0) return false; t = 1 / t;
        float r0 = c0 * t, r1 = (a2 * a9 - a1 * aa) * t, r2 = (a1 * a6 - a2 * a5) * t, r4 = c1 * t, r5 = (a0 * aa - a2 * a8) * t, r6 = (a2 * a4 - a0 * a6) * t, r8 = c2 * t, r9 = (a1 * a8 - a0 * a9) * t, ra = (a0 * a5 - a1 * a4) * t;
        d[o] = r0; d[o + 1] = r1; d[o + 2] = r2; d[o + 3] = -(r0 * x + r1 * y + r2 * z); d[o + 4] = r4; d[o + 5] = r5; d[o + 6] = r6; d[o + 7] = -(r4 * x + r5 * y + r6 * z); d[o + 8] = r8; d[o + 9] = r9; d[o + 10] = ra; d[o + 11] = -(r8 * x + r9 * y + ra * z);
        return true;
    }

    static void rot(float x, float y, float z, float w, float[] d, int o) {
        d[o] = 1 - 2 * (y * y + z * z); d[o + 1] = 2 * (x * y - z * w); d[o + 2] = 2 * (x * z + y * w);
        d[o + 4] = 2 * (x * y + z * w); d[o + 5] = 1 - 2 * (x * x + z * z); d[o + 6] = 2 * (y * z - x * w);
        d[o + 8] = 2 * (x * z - y * w); d[o + 9] = 2 * (y * z + x * w); d[o + 10] = 1 - 2 * (x * x + y * y);
    }

    /** d[o..o+3]=slerp(a[i],b[j],t), matching PZMath.slerp to <1e-6 via minimax acos/sin + sqrt(1-ad^2). */
    static void slerp(float[] a, int i, float[] b, int j, float t, float[] d, int o) {
        float ax = a[i], ay = a[i + 1], az = a[i + 2], aw = a[i + 3], bx = b[j], by = b[j + 1], bz = b[j + 2], bw = b[j + 3];
        float dot = ax * bx + ay * by + az * bz + aw * bw, ad = dot < 0 ? -dot : dot, s0 = 1 - t, s1 = t;
        if (1 - ad > 0.1f) {
            double x = ad;
            double omx = 1.0 - x;
            // Abramowitz & Stegun 4.4.46: max error 2e-8 on [0, 1]
            double g = Math.sqrt(omx) * (1.5707963050 + x * (-0.2145988016 + x * (0.0889789874 + x * (-0.0501743046
                + x * (0.0308918810 + x * (-0.0170881256 + x * (0.0066700901 + x * -0.0012624911)))))));
            double k = 1.0 / Math.sqrt(omx * (1.0 + x));
            double g0 = g * (1.0 - t), g1 = g * t;
            double g0_2 = g0 * g0, g1_2 = g1 * g1;
            double sin0 = g0 * (1.0 + g0_2 * (-0.16666666666666666 + g0_2 * (0.008333333333333333 + g0_2 * (-1.984126984126984E-4 + g0_2 * (2.7557319223985893E-6 - g0_2 * 2.505210838544172E-8)))));
            double sin1 = g1 * (1.0 + g1_2 * (-0.16666666666666666 + g1_2 * (0.008333333333333333 + g1_2 * (-1.984126984126984E-4 + g1_2 * (2.7557319223985893E-6 - g1_2 * 2.505210838544172E-8)))));
            s0 = (float) (sin0 * k);
            s1 = (float) (sin1 * k);
        }
        if (dot < 0) s1 = -s1;
        d[o] = s0 * ax + s1 * bx; d[o + 1] = s0 * ay + s1 * by; d[o + 2] = s0 * az + s1 * bz; d[o + 3] = s0 * aw + s1 * bw;
    }
}

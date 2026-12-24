package pzbutter;

/**
 * texCompressBc7: BC7 mode 6 blocks from RGBA8 (one subset, 7.7.7.7 endpoints with one shared low bit each, 4-bit indices).
 * The same 16 bytes per 4x4 block as BC3, with much finer colour steps. Written from the format's public bit layout.
 * Endpoints are the block's extremes along its widest channel; each other channel follows or opposes that one by the sign
 * of their covariance.
 */
final class Bc7 {
    private Bc7() {}

    static final int GL_FORMAT = 0x8E8C;   // GL_COMPRESSED_RGBA_BPTC_UNORM

    private static final int[] WEIGHT = {0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64};

    /** Maps quantized projection t in [0..64] directly to the nearest BC7 mode-6 4-bit palette index (0..15). */
    private static final byte[] W_TO_IDX = new byte[65];
    static {
        for (int t = 0; t <= 64; t++) {
            int best = 0, bestD = 65;
            for (int k = 0; k < 16; k++) {
                int d = Math.abs(WEIGHT[k] - t);
                if (d < bestD) { bestD = d; best = k; }
            }
            W_TO_IDX[t] = (byte) best;
        }
    }

    // TODO: Variant rounds (V-023)
    /** dst takes Bc3.encodedSize(w, h) bytes. Pixels past the edge repeat the last row and column. Any thread. */
    static void encodeTo(byte[] src, int w, int h, byte[] dst) {
        final int[] px = new int[64];
        final int[] idx = new int[16];
        int out = 0;
        for (int by = 0; by < h; by += 4) {
            boolean fullY = by + 4 <= h;
            for (int bx = 0; bx < w; bx += 4, out += 16) {
                // Fused gather + channel min/max/sum (no per-block allocations)
                int rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0, aMin = 255, aMax = 0;
                int sr = 0, sg = 0, sb = 0, sa = 0;
                if (fullY && bx + 4 <= w) {
                    int base = (by * w + bx) << 2;
                    int stride = w << 2;
                    for (int ty = 0, o = 0; ty < 4; ty++, base += stride) {
                        for (int tx = 0, p = base; tx < 4; tx++, p += 4, o += 4) {
                            int r = src[p] & 255, g = src[p + 1] & 255, b = src[p + 2] & 255, a = src[p + 3] & 255;
                            px[o] = r; px[o + 1] = g; px[o + 2] = b; px[o + 3] = a;
                            if (r < rMin) rMin = r; if (r > rMax) rMax = r; sr += r;
                            if (g < gMin) gMin = g; if (g > gMax) gMax = g; sg += g;
                            if (b < bMin) bMin = b; if (b > bMax) bMax = b; sb += b;
                            if (a < aMin) aMin = a; if (a > aMax) aMax = a; sa += a;
                        }
                    }
                } else {
                    for (int i = 0, o = 0; i < 16; i++, o += 4) {
                        int p = (Math.min(by + (i >> 2), h - 1) * w + Math.min(bx + (i & 3), w - 1)) << 2;
                        int r = src[p] & 255, g = src[p + 1] & 255, b = src[p + 2] & 255, a = src[p + 3] & 255;
                        px[o] = r; px[o + 1] = g; px[o + 2] = b; px[o + 3] = a;
                        if (r < rMin) rMin = r; if (r > rMax) rMax = r; sr += r;
                        if (g < gMin) gMin = g; if (g > gMax) gMax = g; sg += g;
                        if (b < bMin) bMin = b; if (b > bMax) bMax = b; sb += b;
                        if (a < aMin) aMin = a; if (a > aMax) aMax = a; sa += a;
                    }
                }

                // Widest channel and covariance signs (one pass over the 16 pixels)
                int rSpan = rMax - rMin, gSpan = gMax - gMin, bSpan = bMax - bMin, aSpan = aMax - aMin;
                int widest = 0, span = rSpan, wSum = sr;
                if (gSpan > span) { span = gSpan; widest = 1; wSum = sg; }
                if (bSpan > span) { span = bSpan; widest = 2; wSum = sb; }
                if (aSpan > span) { span = aSpan; widest = 3; wSum = sa; }
                int e0r = rMin, e1r = rMax, e0g = gMin, e1g = gMax, e0b = bMin, e1b = bMax, e0a = aMin, e1a = aMax;
                if (span > 0) {
                    long covR = 0, covG = 0, covB = 0, covA = 0;
                    for (int o = 0; o < 64; o += 4) {
                        long dw = (px[o + widest] << 4) - wSum;
                        covR += ((px[o] << 4) - sr) * dw;
                        covG += ((px[o + 1] << 4) - sg) * dw;
                        covB += ((px[o + 2] << 4) - sb) * dw;
                        covA += ((px[o + 3] << 4) - sa) * dw;
                    }
                    if (widest != 0 && covR < 0) { int t = e0r; e0r = e1r; e1r = t; }
                    if (widest != 1 && covG < 0) { int t = e0g; e0g = e1g; e1g = t; }
                    if (widest != 2 && covB < 0) { int t = e0b; e0b = e1b; e1b = t; }
                    if (widest != 3 && covA < 0) { int t = e0a; e0a = e1a; e1a = t; }
                }

                // Quantize endpoints to 7.7.7.7 + shared p-bit (inlined, zero arrays)
                int q0r0 = clamp7((e0r + 1) >> 1), q0g0 = clamp7((e0g + 1) >> 1), q0b0 = clamp7((e0b + 1) >> 1), q0a0 = clamp7((e0a + 1) >> 1);
                int q0r1 = clamp7(e0r >> 1), q0g1 = clamp7(e0g >> 1), q0b1 = clamp7(e0b >> 1), q0a1 = clamp7(e0a >> 1);
                int err0 = sq((q0r0 << 1) - e0r) + sq((q0g0 << 1) - e0g) + sq((q0b0 << 1) - e0b) + sq((q0a0 << 1) - e0a);
                int err1 = sq((q0r1 << 1 | 1) - e0r) + sq((q0g1 << 1 | 1) - e0g) + sq((q0b1 << 1 | 1) - e0b) + sq((q0a1 << 1 | 1) - e0a);
                int p0 = err1 < err0 ? 1 : 0;
                int q0r = p0 == 0 ? q0r0 : q0r1, q0g = p0 == 0 ? q0g0 : q0g1, q0b = p0 == 0 ? q0b0 : q0b1, q0a = p0 == 0 ? q0a0 : q0a1;

                int q1r0 = clamp7((e1r + 1) >> 1), q1g0 = clamp7((e1g + 1) >> 1), q1b0 = clamp7((e1b + 1) >> 1), q1a0 = clamp7((e1a + 1) >> 1);
                int q1r1 = clamp7(e1r >> 1), q1g1 = clamp7(e1g >> 1), q1b1 = clamp7(e1b >> 1), q1a1 = clamp7(e1a >> 1);
                err0 = sq((q1r0 << 1) - e1r) + sq((q1g0 << 1) - e1g) + sq((q1b0 << 1) - e1b) + sq((q1a0 << 1) - e1a);
                err1 = sq((q1r1 << 1 | 1) - e1r) + sq((q1g1 << 1 | 1) - e1g) + sq((q1b1 << 1 | 1) - e1b) + sq((q1a1 << 1 | 1) - e1a);
                int p1 = err1 < err0 ? 1 : 0;
                int q1r = p1 == 0 ? q1r0 : q1r1, q1g = p1 == 0 ? q1g0 : q1g1, q1b = p1 == 0 ? q1b0 : q1b1, q1a = p1 == 0 ? q1a0 : q1a1;

                // O(1) 1D orthogonal projection onto quantized endpoint segment (replaces 16x16x4 brute-force search)
                int r0 = q0r << 1 | p0, g0 = q0g << 1 | p0, b0 = q0b << 1 | p0, a0 = q0a << 1 | p0;
                int dr = (q1r << 1 | p1) - r0, dg = (q1g << 1 | p1) - g0, db = (q1b << 1 | p1) - b0, da = (q1a << 1 | p1) - a0;
                int dd = dr * dr + dg * dg + db * db + da * da;
                if (dd == 0) {
                    for (int i = 0; i < 16; i++) idx[i] = 0;
                } else {
                    int half = dd >>> 1;
                    for (int i = 0, o = 0; i < 16; i++, o += 4) {
                        int dot = (px[o] - r0) * dr + (px[o + 1] - g0) * dg + (px[o + 2] - b0) * db + (px[o + 3] - a0) * da;
                        int t = dot <= 0 ? 0 : dot >= dd ? 64 : (dot * 64 + half) / dd;
                        idx[i] = W_TO_IDX[t];
                    }
                }

                // the first pixel's index is stored without its top bit: swap the ends when it would need it
                if (idx[0] >= 8) {
                    int t;
                    t = q0r; q0r = q1r; q1r = t; t = q0g; q0g = q1g; q1g = t;
                    t = q0b; q0b = q1b; q1b = t; t = q0a; q0a = q1a; q1a = t;
                    t = p0; p0 = p1; p1 = t;
                    for (int i = 0; i < 16; i++) idx[i] = 15 - idx[i];
                }
                long lo = (1L << 6)
                    | ((long) q0r << 7) | ((long) q1r << 14)
                    | ((long) q0g << 21) | ((long) q1g << 28)
                    | ((long) q0b << 35) | ((long) q1b << 42)
                    | ((long) q0a << 49) | ((long) q1a << 56)
                    | ((long) p0 << 63);
                long hi = p1 | ((long) idx[0] << 1);
                for (int i = 1; i < 16; i++) hi |= (long) idx[i] << (i << 2);
                dst[out] = (byte) lo; dst[out + 1] = (byte) (lo >>> 8); dst[out + 2] = (byte) (lo >>> 16); dst[out + 3] = (byte) (lo >>> 24);
                dst[out + 4] = (byte) (lo >>> 32); dst[out + 5] = (byte) (lo >>> 40); dst[out + 6] = (byte) (lo >>> 48); dst[out + 7] = (byte) (lo >>> 56);
                dst[out + 8] = (byte) hi; dst[out + 9] = (byte) (hi >>> 8); dst[out + 10] = (byte) (hi >>> 16); dst[out + 11] = (byte) (hi >>> 24);
                dst[out + 12] = (byte) (hi >>> 32); dst[out + 13] = (byte) (hi >>> 40); dst[out + 14] = (byte) (hi >>> 48); dst[out + 15] = (byte) (hi >>> 56);
            }
        }
    }

    private static int clamp7(int v) { return v < 0 ? 0 : Math.min(127, v); }
    private static int sq(int d) { return d * d; }
}

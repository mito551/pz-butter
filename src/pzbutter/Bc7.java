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

    // TODO: Variant rounds (V-023)
    /** dst takes Bc3.encodedSize(w, h) bytes. Pixels past the edge repeat the last row and column. Any thread. */
    static void encodeTo(byte[] src, int w, int h, byte[] dst) {
        int[] px = new int[64], e0 = new int[4], e1 = new int[4], q0 = new int[4], q1 = new int[4], idx = new int[16], pal = new int[64];
        int out = 0;
        for (int by = 0; by < h; by += 4)
            for (int bx = 0; bx < w; bx += 4, out += 16) {
                for (int i = 0; i < 16; i++) {
                    int p = (Math.min(by + (i >> 2), h - 1) * w + Math.min(bx + (i & 3), w - 1)) << 2;
                    for (int c = 0; c < 4; c++) px[i * 4 + c] = src[p + c] & 255;
                }
                endpoints(px, e0, e1);
                int p0 = quantize(e0, q0), p1 = quantize(e1, q1);
                for (int k = 0; k < 16; k++)
                    for (int c = 0; c < 4; c++)
                        pal[k * 4 + c] = ((64 - WEIGHT[k]) * (q0[c] << 1 | p0) + WEIGHT[k] * (q1[c] << 1 | p1) + 32) >> 6;
                for (int i = 0; i < 16; i++) idx[i] = nearest(px, i, pal);
                // the first pixel's index is stored without its top bit: swap the ends when it would need it
                if (idx[0] >= 8) {
                    int[] t = q0; q0 = q1; q1 = t;
                    int tp = p0; p0 = p1; p1 = tp;
                    for (int i = 0; i < 16; i++) idx[i] = 15 - idx[i];
                }
                long lo = 1L << 6, hi;   // mode 6: six zeros, then a one
                int at = 7;
                for (int c = 0; c < 4; c++) {
                    lo |= (long) q0[c] << at; at += 7;
                    lo |= (long) q1[c] << at; at += 7;
                }
                lo |= (long) p0 << 63;
                hi = p1;
                hi |= (long) idx[0] << 1;
                for (int i = 1; i < 16; i++) hi |= (long) idx[i] << (4 * i);
                for (int b = 0; b < 8; b++) {
                    dst[out + b] = (byte) (lo >>> (8 * b));
                    dst[out + 8 + b] = (byte) (hi >>> (8 * b));
                }
            }
    }

    private static void endpoints(int[] px, int[] lo, int[] hi) {
        int widest = 0, span = -1;
        int[] sum = new int[4];
        for (int c = 0; c < 4; c++) {
            int min = 255, max = 0;
            for (int i = 0; i < 16; i++) {
                int v = px[i * 4 + c];
                min = Math.min(min, v); max = Math.max(max, v); sum[c] += v;
            }
            lo[c] = min; hi[c] = max;
            if (max - min > span) { span = max - min; widest = c; }
        }
        for (int c = 0; c < 4; c++) {
            if (c == widest) continue;
            long cov = 0;
            for (int i = 0; i < 16; i++) cov += (long) (px[i * 4 + c] * 16 - sum[c]) * (px[i * 4 + widest] * 16 - sum[widest]);
            if (cov < 0) { int t = lo[c]; lo[c] = hi[c]; hi[c] = t; }
        }
    }

    /** The 7-bit values and shared low bit nearest to the wanted 8-bit endpoint. */
    private static int quantize(int[] want, int[] q) {
        int bestP = 0, bestErr = Integer.MAX_VALUE;
        for (int p = 0; p < 2; p++) {
            int err = 0;
            for (int c = 0; c < 4; c++) {
                int v = Math.max(0, Math.min(127, (want[c] - p + 1) >> 1)), d = (v << 1 | p) - want[c];
                err += d * d;
            }
            if (err < bestErr) { bestErr = err; bestP = p; }
        }
        for (int c = 0; c < 4; c++) q[c] = Math.max(0, Math.min(127, (want[c] - bestP + 1) >> 1));
        return bestP;
    }

    private static int nearest(int[] px, int i, int[] pal) {
        int best = 0, bestErr = Integer.MAX_VALUE;
        for (int k = 0; k < 16; k++) {
            int err = 0;
            for (int c = 0; c < 4; c++) { int d = pal[k * 4 + c] - px[i * 4 + c]; err += d * d; }
            if (err < bestErr) { bestErr = err; best = k; }
        }
        return best;
    }
}

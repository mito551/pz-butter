package pzbutter;

import java.util.Random;

/** Bc7 mode 6 against a decoder written here from the bit layout. */
final class Bc7Test {
    private static final int[] W = {0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64};

    static void run() {
        // flat blocks come back within the shared low bit
        for (int[] c : new int[][] {{0, 0, 0, 0}, {255, 255, 255, 255}, {255, 0, 0, 255}, {12, 200, 77, 128}, {1, 2, 3, 254}}) {
            byte[] src = new byte[64];
            for (int i = 0; i < 64; i++) src[i] = (byte) c[i & 3];
            check(maxError(src, 4, 4) <= 1, "flat " + java.util.Arrays.toString(c));
        }
        // a ramp, and the same ramp reversed (the anchor pixel at the far end forces the endpoint swap)
        for (boolean rev : new boolean[] {false, true}) {
            byte[] src = new byte[64];
            for (int i = 0; i < 16; i++) {
                int v = (rev ? 15 - i : i) * 17;
                src[i * 4] = (byte) v; src[i * 4 + 1] = (byte) v; src[i * 4 + 2] = (byte) (255 - v); src[i * 4 + 3] = (byte) 255;
            }
            check(maxError(src, 4, 4) <= 6, "ramp with an opposed channel, reversed=" + rev);
        }
        // smooth noisy images of odd sizes: closer than BC3
        Random r = new Random(7);
        for (int[] size : new int[][] {{64, 64}, {5, 3}, {1, 1}, {62, 18}}) {
            int w = size[0], h = size[1];
            byte[] src = new byte[w * h * 4];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    int p = (y * w + x) * 4, base = x * 3 + y * 2;
                    src[p] = (byte) Math.min(255, base + r.nextInt(4));
                    src[p + 1] = (byte) Math.min(255, base / 2 + 60 + r.nextInt(4));
                    src[p + 2] = (byte) Math.max(0, 230 - base);
                    src[p + 3] = (byte) (x < w / 2 ? 255 : 200 + r.nextInt(4));
                }
            long err = squared(src, w, h);
            check(err / (double) (w * h * 4) < 12, "mean squared error " + err / (double) (w * h * 4) + " at " + w + "x" + h);
        }
    }

    private static int maxError(byte[] src, int w, int h) {
        byte[] got = decode(src, w, h);
        int max = 0;
        for (int i = 0; i < src.length; i++) max = Math.max(max, Math.abs((got[i] & 255) - (src[i] & 255)));
        return max;
    }

    private static long squared(byte[] src, int w, int h) {
        byte[] got = decode(src, w, h);
        long sum = 0;
        for (int i = 0; i < src.length; i++) { int d = (got[i] & 255) - (src[i] & 255); sum += (long) d * d; }
        return sum;
    }

    private static byte[] decode(byte[] src, int w, int h) {
        byte[] enc = new byte[Bc3.encodedSize(w, h)], out = new byte[w * h * 4];
        Bc7.encodeTo(src, w, h, enc);
        int bw = (w + 3) / 4;
        for (int b = 0; b < enc.length / 16; b++) {
            java.math.BigInteger bits = java.math.BigInteger.ZERO;
            for (int i = 15; i >= 0; i--) bits = bits.shiftLeft(8).or(java.math.BigInteger.valueOf(enc[b * 16 + i] & 255));
            check(take(bits, 0, 7) == 64, "mode 6 header");
            int[] e0 = new int[4], e1 = new int[4];
            int p0 = take(bits, 63, 1), p1 = take(bits, 64, 1);
            for (int c = 0; c < 4; c++) {
                e0[c] = take(bits, 7 + c * 14, 7) << 1 | p0;
                e1[c] = take(bits, 14 + c * 14, 7) << 1 | p1;
            }
            int at = 65;
            for (int i = 0; i < 16; i++) {
                int n = i == 0 ? 3 : 4, k = take(bits, at, n);
                at += n;
                int x = (b % bw) * 4 + (i & 3), y = (b / bw) * 4 + (i >> 2);
                if (x >= w || y >= h) continue;
                for (int c = 0; c < 4; c++) out[(y * w + x) * 4 + c] = (byte) (((64 - W[k]) * e0[c] + W[k] * e1[c] + 32) >> 6);
            }
        }
        return out;
    }

    private static int take(java.math.BigInteger bits, int from, int n) { return bits.shiftRight(from).intValue() & ((1 << n) - 1); }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

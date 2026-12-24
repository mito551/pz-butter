package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * BC3 (DXT5) encoder for 4x4 blocks of RGBA8, as stock uploads it (premultiplied on the mip path, straight on the no-mip path).
 * Colour endpoints span the block's box along its colour line (variant round V11e: variant A's shape, 1.7x ours).
 */
public final class Bc3 {
    private Bc3() {}

    private static final byte[] ROUND5 = new byte[256];
    private static final byte[] ROUND6 = new byte[256];
    static {
        for (int i = 0; i < 256; i++) {
            ROUND5[i] = (byte) ((i * 31 + 127) / 255);
            ROUND6[i] = (byte) ((i * 63 + 127) / 255);
        }
    }

    /** Changes whenever the encoder's output changes: texCompressDiskCache keeps its blocks until it does. */
    public static final int VERSION = 2;

    public static int encodedSize(int w, int h) { return ((w + 3) >>> 2) * ((h + 3) >>> 2) * 16; }

    public static ByteBuffer encode(ByteBuffer rgba, int w, int h) {
        int size = encodedSize(w, h);
        int srcOff = 0;
        byte[] src;
        if (rgba.hasArray()) {
            src = rgba.array();
            srcOff = rgba.arrayOffset() + rgba.position();
        } else {
            src = new byte[w * h * 4];
            ByteBuffer d = rgba.duplicate();
            d.get(src);
        }
        byte[] dst = new byte[size];
        encodeTo(src, srcOff, w, h, dst);
        ByteBuffer out = ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN);
        out.put(dst);
        out.flip();
        return out;
    }

    static void encodeTo(byte[] src, int w, int h, byte[] dst) {
        encodeTo(src, 0, w, h, dst);
    }

    /** Maps linear alpha step 0..7 (from a0 down to a1) to BC3 3-bit alpha index when a0 > a1. */
    private static final int[] ALPHA_IDX = { 0, 2, 3, 4, 5, 6, 7, 1 };

    private static void encodeTo(byte[] src, int srcOff, int w, int h, byte[] dst) {
        int bw = (w + 3) >>> 2;
        int bh = (h + 3) >>> 2;
        int[] pix = new int[16];
        int stride = w << 2;
        int d = 0;
        for (int by = 0; by < bh; by++) {
            int oy = by << 2;
            boolean fullY = oy + 4 <= h;
            for (int bx = 0; bx < bw; bx++, d += 16) {
                int ox = bx << 2;
                // Fused gather + min/max/covariance (zero per-block array allocations)
                int aMin = 255, aMax = 0;
                int rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0;
                int sr = 0, sg = 0, sb = 0, srg = 0, srb = 0, sgb = 0;
                if (fullY && ox + 4 <= w) {
                    int rowBase = oy * stride + (ox << 2) + srcOff;
                    for (int ty = 0, idx = 0; ty < 4; ty++, rowBase += stride) {
                        for (int tx = 0, p = rowBase; tx < 4; tx++, p += 4, idx++) {
                            int r = src[p] & 255, g = src[p + 1] & 255, b = src[p + 2] & 255, a = src[p + 3] & 255;
                            pix[idx] = (a << 24) | (r << 16) | (g << 8) | b;
                            if (a < aMin) aMin = a; if (a > aMax) aMax = a;
                            if (r < rMin) rMin = r; if (r > rMax) rMax = r;
                            if (g < gMin) gMin = g; if (g > gMax) gMax = g;
                            if (b < bMin) bMin = b; if (b > bMax) bMax = b;
                            sr += r; sg += g; sb += b;
                            srg += r * g; srb += r * b; sgb += g * b;
                        }
                    }
                } else {
                    for (int ty = 0, idx = 0; ty < 4; ty++) {
                        int y = oy + ty;
                        if (y >= h) y = h - 1;
                        int rowBase = y * stride + srcOff;
                        for (int tx = 0; tx < 4; tx++, idx++) {
                            int x = ox + tx;
                            if (x >= w) x = w - 1;
                            int p = rowBase + (x << 2);
                            int r = src[p] & 255, g = src[p + 1] & 255, b = src[p + 2] & 255, a = src[p + 3] & 255;
                            pix[idx] = (a << 24) | (r << 16) | (g << 8) | b;
                            if (a < aMin) aMin = a; if (a > aMax) aMax = a;
                            if (r < rMin) rMin = r; if (r > rMax) rMax = r;
                            if (g < gMin) gMin = g; if (g > gMax) gMax = g;
                            if (b < bMin) bMin = b; if (b > bMax) bMax = b;
                            sr += r; sg += g; sb += b;
                            srg += r * g; srb += r * b; sgb += g * b;
                        }
                    }
                }

                // the colour line's direction: against the widest channel, a channel whose covariance is negative runs the other way
                int covRG = (srg << 4) - sr * sg, covRB = (srb << 4) - sr * sb, covGB = (sgb << 4) - sg * sb;
                int rExt = rMax - rMin, gExt = gMax - gMin, bExt = bMax - bMin;
                int rInset = rExt >>> 4, gInset = gExt >>> 4, bInset = bExt >>> 4;
                rMin += rInset; rMax -= rInset;
                gMin += gInset; gMax -= gInset;
                bMin += bInset; bMax -= bInset;

                int a0 = aMax, a1 = aMin;
                boolean flipR, flipG, flipB;
                if (rExt >= gExt && rExt >= bExt) { flipR = false; flipG = covRG < 0; flipB = covRB < 0; }
                else if (gExt >= bExt) { flipG = false; flipR = covRG < 0; flipB = covGB < 0; }
                else { flipB = false; flipR = covRB < 0; flipG = covGB < 0; }
                int rHi = flipR ? rMin : rMax, rLo = flipR ? rMax : rMin;
                int gHi = flipG ? gMin : gMax, gLo = flipG ? gMax : gMin;
                int bHi = flipB ? bMin : bMax, bLo = flipB ? bMax : bMin;
                int c0 = ((ROUND5[rHi] & 255) << 11) | ((ROUND6[gHi] & 255) << 5) | (ROUND5[bHi] & 255);
                int c1 = ((ROUND5[rLo] & 255) << 11) | ((ROUND6[gLo] & 255) << 5) | (ROUND5[bLo] & 255);
                if (c0 < c1) { int t = c0; c0 = c1; c1 = t; }

                // O(1) linear alpha quantization (a0 >= a1 always, so 8-level ramp whenever a0 > a1)
                long alphaBits = 0;
                int aDiff = a0 - a1;
                if (aDiff > 0) {
                    int aHalf = aDiff >>> 1;
                    for (int i = 0; i < 16; i++) {
                        int a = pix[i] >>> 24;
                        int step = ((a0 - a) * 7 + aHalf) / aDiff;
                        alphaBits |= (long) ALPHA_IDX[step] << (3 * i);
                    }
                }

                // O(1) 1D RGB dot-product projection onto (e1 - e0) with 3 midpoint comparisons (zero arrays, zero divisions)
                int r0 = ((c0 >>> 11) & 31); r0 = (r0 << 3) | (r0 >>> 2);
                int g0 = ((c0 >>> 5) & 63);  g0 = (g0 << 2) | (g0 >>> 4);
                int b0 = (c0 & 31);          b0 = (b0 << 3) | (b0 >>> 2);
                int r1 = ((c1 >>> 11) & 31); r1 = (r1 << 3) | (r1 >>> 2);
                int g1 = ((c1 >>> 5) & 63);  g1 = (g1 << 2) | (g1 >>> 4);
                int b1 = (c1 & 31);          b1 = (b1 << 3) | (b1 >>> 2);
                int dr = r1 - r0, dg = g1 - g0, db = b1 - b0;
                int dd = dr * dr + dg * dg + db * db;
                int colorBits = 0;
                if (dd > 0) {
                    int t1 = dd, t2 = dd * 3, t3 = dd * 5;
                    for (int i = 0; i < 16; i++) {
                        int v = pix[i];
                        int dot6 = (((v >>> 16) & 255) - r0) * dr + (((v >>> 8) & 255) - g0) * dg + ((v & 255) - b0) * db;
                        dot6 = (dot6 << 2) + (dot6 << 1);   // 6 * dot
                        int best = dot6 < t1 ? 0 : dot6 < t2 ? 2 : dot6 < t3 ? 3 : 1;
                        colorBits |= best << (i << 1);
                    }
                }

                dst[d] = (byte) a0;
                dst[d + 1] = (byte) a1;
                dst[d + 2] = (byte) alphaBits;
                dst[d + 3] = (byte) (alphaBits >>> 8);
                dst[d + 4] = (byte) (alphaBits >>> 16);
                dst[d + 5] = (byte) (alphaBits >>> 24);
                dst[d + 6] = (byte) (alphaBits >>> 32);
                dst[d + 7] = (byte) (alphaBits >>> 40);
                dst[d + 8] = (byte) c0;
                dst[d + 9] = (byte) (c0 >>> 8);
                dst[d + 10] = (byte) c1;
                dst[d + 11] = (byte) (c1 >>> 8);
                dst[d + 12] = (byte) colorBits;
                dst[d + 13] = (byte) (colorBits >>> 8);
                dst[d + 14] = (byte) (colorBits >>> 16);
                dst[d + 15] = (byte) (colorBits >>> 24);
            }
        }
    }
}

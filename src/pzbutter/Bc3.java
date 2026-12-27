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
    /** Bit-exact reciprocal table: (((a0 - a) * 7 + (aDiff >>> 1)) * ALPHA_RECIP[aDiff]) >>> 20 == ((a0 - a) * 7 + (aDiff >>> 1)) / aDiff for all 1..255. */
    private static final int[] ALPHA_RECIP = new int[256];
    private static final java.lang.invoke.VarHandle INT_LE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle LONG_LE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    static {
        for (int i = 0; i < 256; i++) {
            ROUND5[i] = (byte) ((i * 31 + 127) / 255);
            ROUND6[i] = (byte) ((i * 63 + 127) / 255);
            if (i > 0) ALPHA_RECIP[i] = ((1 << 20) + i - 1) / i;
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
                int p0px;
                boolean same = true;
                if (fullY && ox + 4 <= w) {
                    int rowBase = oy * stride + (ox << 2) + srcOff;
                    p0px = (int) INT_LE.get(src, rowBase);
                    for (int ty = 0, idx = 0; ty < 4; ty++, rowBase += stride) {
                        int v0 = (int) INT_LE.get(src, rowBase);
                        int v1 = (int) INT_LE.get(src, rowBase + 4);
                        int v2 = (int) INT_LE.get(src, rowBase + 8);
                        int v3 = (int) INT_LE.get(src, rowBase + 12);
                        pix[idx] = v0; pix[idx + 1] = v1; pix[idx + 2] = v2; pix[idx + 3] = v3;
                        idx += 4;
                        if (((v0 ^ p0px) | (v1 ^ p0px) | (v2 ^ p0px) | (v3 ^ p0px)) != 0) same = false;
                    }
                } else {
                    p0px = (int) INT_LE.get(src, Math.min(oy, h - 1) * stride + (Math.min(ox, w - 1) << 2) + srcOff);
                    for (int ty = 0, idx = 0; ty < 4; ty++) {
                        int y = oy + ty;
                        if (y >= h) y = h - 1;
                        int rowBase = y * stride + srcOff;
                        for (int tx = 0; tx < 4; tx++, idx++) {
                            int x = ox + tx;
                            if (x >= w) x = w - 1;
                            int v = (int) INT_LE.get(src, rowBase + (x << 2));
                            pix[idx] = v;
                            if (v != p0px) same = false;
                        }
                    }
                }

                // Solid 4x4 block fast path (bit-exact with full path: a0=a1=a, c0=c1=rgb565, all indices=0)
                if (same) {
                    int a = p0px >>> 24;
                    int c = ((ROUND5[p0px & 255] & 255) << 11) | ((ROUND6[(p0px >>> 8) & 255] & 255) << 5) | (ROUND5[(p0px >>> 16) & 255] & 255);
                    LONG_LE.set(dst, d, (long) (a | (a << 8)));
                    LONG_LE.set(dst, d + 8, (c | ((long) c << 16)));
                    continue;
                }

                // Min/max/covariance over gathered RGBA int pixels (R in [0..7], G in [8..15], B in [16..23], A in [24..31])
                int aMin = 255, aMax = 0;
                int rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0;
                int sr = 0, sg = 0, sb = 0, srg = 0, srb = 0, sgb = 0;
                for (int i = 0; i < 16; i++) {
                    int v = pix[i];
                    int r = v & 255, g = (v >>> 8) & 255, b = (v >>> 16) & 255, a = v >>> 24;
                    if (a < aMin) aMin = a; if (a > aMax) aMax = a;
                    if (r < rMin) rMin = r; if (r > rMax) rMax = r;
                    if (g < gMin) gMin = g; if (g > gMax) gMax = g;
                    if (b < bMin) bMin = b; if (b > bMax) bMax = b;
                    sr += r; sg += g; sb += b;
                    srg += r * g; srb += r * b; sgb += g * b;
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

                // Division-free bit-exact alpha quantization via reciprocal multiply
                long alphaBits = 0;
                int aDiff = a0 - a1;
                if (aDiff > 0) {
                    int aHalf = aDiff >>> 1;
                    int rec = ALPHA_RECIP[aDiff];
                    for (int i = 0; i < 16; i++) {
                        int a = pix[i] >>> 24;
                        int step = (((a0 - a) * 7 + aHalf) * rec) >>> 20;
                        alphaBits |= (long) ALPHA_IDX[step] << (3 * i);
                    }
                }

                // O(1) 1D RGB dot-product projection with hoisted 6*d and folded bias (bit-exact)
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
                    int dr6 = (dr << 2) + (dr << 1);
                    int dg6 = (dg << 2) + (dg << 1);
                    int db6 = (db << 2) + (db << 1);
                    int bias = r0 * dr6 + g0 * dg6 + b0 * db6;
                    int t1 = dd + bias, t2 = dd * 3 + bias, t3 = dd * 5 + bias;
                    for (int i = 0; i < 16; i++) {
                        int v = pix[i];
                        int dot6 = (v & 255) * dr6 + ((v >>> 8) & 255) * dg6 + ((v >>> 16) & 255) * db6;
                        int best = dot6 < t1 ? 0 : dot6 < t2 ? 2 : dot6 < t3 ? 3 : 1;
                        colorBits |= best << (i << 1);
                    }
                }

                LONG_LE.set(dst, d, (long) (a0 | (a1 << 8)) | (alphaBits << 16));
                LONG_LE.set(dst, d + 8, (c0 | ((long) c1 << 16)) | ((long) colorBits << 32));
            }
        }
    }
}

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
    private static final java.lang.invoke.VarHandle INT_LE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle LONG_LE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, java.nio.ByteOrder.LITTLE_ENDIAN);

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
        final int[] px = new int[16];
        int out = 0;
        int stride = w << 2;
        for (int by = 0; by < h; by += 4) {
            boolean fullY = by + 4 <= h;
            for (int bx = 0; bx < w; bx += 4, out += 16) {
                int p0px;
                boolean same = true;
                if (fullY && bx + 4 <= w) {
                    int base = (by * w + bx) << 2;
                    p0px = (int) INT_LE.get(src, base);
                    for (int ty = 0, i = 0; ty < 4; ty++, base += stride) {
                        int v0 = (int) INT_LE.get(src, base);
                        int v1 = (int) INT_LE.get(src, base + 4);
                        int v2 = (int) INT_LE.get(src, base + 8);
                        int v3 = (int) INT_LE.get(src, base + 12);
                        px[i] = v0; px[i + 1] = v1; px[i + 2] = v2; px[i + 3] = v3;
                        i += 4;
                        if (((v0 ^ p0px) | (v1 ^ p0px) | (v2 ^ p0px) | (v3 ^ p0px)) != 0) same = false;
                    }
                } else {
                    p0px = (int) INT_LE.get(src, (Math.min(by, h - 1) * w + Math.min(bx, w - 1)) << 2);
                    for (int i = 0; i < 16; i++) {
                        int p = (Math.min(by + (i >> 2), h - 1) * w + Math.min(bx + (i & 3), w - 1)) << 2;
                        int v = (int) INT_LE.get(src, p);
                        px[i] = v;
                        if (v != p0px) same = false;
                    }
                }

                if (same) {
                    int r = p0px & 255, g = (p0px >>> 8) & 255, b = (p0px >>> 16) & 255, a = p0px >>> 24;
                    int qr0 = clamp7((r + 1) >> 1), qg0 = clamp7((g + 1) >> 1), qb0 = clamp7((b + 1) >> 1), qa0 = clamp7((a + 1) >> 1);
                    int qr1 = r >> 1, qg1 = g >> 1, qb1 = b >> 1, qa1 = a >> 1;
                    int err0 = sq((qr0 << 1) - r) + sq((qg0 << 1) - g) + sq((qb0 << 1) - b) + sq((qa0 << 1) - a);
                    int err1 = sq((qr1 << 1 | 1) - r) + sq((qg1 << 1 | 1) - g) + sq((qb1 << 1 | 1) - b) + sq((qa1 << 1 | 1) - a);
                    int pb = err1 < err0 ? 1 : 0;
                    int qr = pb == 0 ? qr0 : qr1, qg = pb == 0 ? qg0 : qg1, qb = pb == 0 ? qb0 : qb1, qa = pb == 0 ? qa0 : qa1;
                    long lo = (1L << 6)
                        | ((long) qr << 7) | ((long) qr << 14)
                        | ((long) qg << 21) | ((long) qg << 28)
                        | ((long) qb << 35) | ((long) qb << 42)
                        | ((long) qa << 49) | ((long) qa << 56)
                        | ((long) pb << 63);
                    LONG_LE.set(dst, out, lo);
                    LONG_LE.set(dst, out + 8, (long) pb);
                    continue;
                }

                // Single fused pass for min/max/sum + all 6 cross-products (eliminates separate covariance pass!)
                int rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0, aMin = 255, aMax = 0;
                int sr = 0, sg = 0, sb = 0, sa = 0;
                int srg = 0, srb = 0, sra = 0, sgb = 0, sga = 0, sba = 0;
                for (int i = 0; i < 16; i++) {
                    int v = px[i];
                    int r = v & 255, g = (v >>> 8) & 255, b = (v >>> 16) & 255, a = v >>> 24;
                    if (r < rMin) rMin = r; if (r > rMax) rMax = r; sr += r;
                    if (g < gMin) gMin = g; if (g > gMax) gMax = g; sg += g;
                    if (b < bMin) bMin = b; if (b > bMax) bMax = b; sb += b;
                    if (a < aMin) aMin = a; if (a > aMax) aMax = a; sa += a;
                    srg += r * g; srb += r * b; sra += r * a;
                    sgb += g * b; sga += g * a; sba += b * a;
                }

                int rSpan = rMax - rMin, gSpan = gMax - gMin, bSpan = bMax - bMin, aSpan = aMax - aMin;
                int widest = 0, span = rSpan;
                if (gSpan > span) { span = gSpan; widest = 1; }
                if (bSpan > span) { span = bSpan; widest = 2; }
                if (aSpan > span) { widest = 3; }
                int e0r = rMin, e1r = rMax, e0g = gMin, e1g = gMax, e0b = bMin, e1b = bMax, e0a = aMin, e1a = aMax;
                int covRG = (srg << 4) - sr * sg, covRB = (srb << 4) - sr * sb, covRA = (sra << 4) - sr * sa;
                int covGB = (sgb << 4) - sg * sb, covGA = (sga << 4) - sg * sa, covBA = (sba << 4) - sb * sa;
                if (widest == 0) {
                    if (covRG < 0) { int t = e0g; e0g = e1g; e1g = t; }
                    if (covRB < 0) { int t = e0b; e0b = e1b; e1b = t; }
                    if (covRA < 0) { int t = e0a; e0a = e1a; e1a = t; }
                } else if (widest == 1) {
                    if (covRG < 0) { int t = e0r; e0r = e1r; e1r = t; }
                    if (covGB < 0) { int t = e0b; e0b = e1b; e1b = t; }
                    if (covGA < 0) { int t = e0a; e0a = e1a; e1a = t; }
                } else if (widest == 2) {
                    if (covRB < 0) { int t = e0r; e0r = e1r; e1r = t; }
                    if (covGB < 0) { int t = e0g; e0g = e1g; e1g = t; }
                    if (covBA < 0) { int t = e0a; e0a = e1a; e1a = t; }
                } else {
                    if (covRA < 0) { int t = e0r; e0r = e1r; e1r = t; }
                    if (covGA < 0) { int t = e0g; e0g = e1g; e1g = t; }
                    if (covBA < 0) { int t = e0b; e0b = e1b; e1b = t; }
                }

                // Quantize endpoints to 7.7.7.7 + shared p-bit
                int q0r0 = clamp7((e0r + 1) >> 1), q0g0 = clamp7((e0g + 1) >> 1), q0b0 = clamp7((e0b + 1) >> 1), q0a0 = clamp7((e0a + 1) >> 1);
                int q0r1 = e0r >> 1, q0g1 = e0g >> 1, q0b1 = e0b >> 1, q0a1 = e0a >> 1;
                int err0 = sq((q0r0 << 1) - e0r) + sq((q0g0 << 1) - e0g) + sq((q0b0 << 1) - e0b) + sq((q0a0 << 1) - e0a);
                int err1 = sq((q0r1 << 1 | 1) - e0r) + sq((q0g1 << 1 | 1) - e0g) + sq((q0b1 << 1 | 1) - e0b) + sq((q0a1 << 1 | 1) - e0a);
                int p0 = err1 < err0 ? 1 : 0;
                int q0r = p0 == 0 ? q0r0 : q0r1, q0g = p0 == 0 ? q0g0 : q0g1, q0b = p0 == 0 ? q0b0 : q0b1, q0a = p0 == 0 ? q0a0 : q0a1;

                int q1r0 = clamp7((e1r + 1) >> 1), q1g0 = clamp7((e1g + 1) >> 1), q1b0 = clamp7((e1b + 1) >> 1), q1a0 = clamp7((e1a + 1) >> 1);
                int q1r1 = e1r >> 1, q1g1 = e1g >> 1, q1b1 = e1b >> 1, q1a1 = e1a >> 1;
                err0 = sq((q1r0 << 1) - e1r) + sq((q1g0 << 1) - e1g) + sq((q1b0 << 1) - e1b) + sq((q1a0 << 1) - e1a);
                err1 = sq((q1r1 << 1 | 1) - e1r) + sq((q1g1 << 1 | 1) - e1g) + sq((q1b1 << 1 | 1) - e1b) + sq((q1a1 << 1 | 1) - e1a);
                int p1 = err1 < err0 ? 1 : 0;
                int q1r = p1 == 0 ? q1r0 : q1r1, q1g = p1 == 0 ? q1g0 : q1g1, q1b = p1 == 0 ? q1b0 : q1b1, q1a = p1 == 0 ? q1a0 : q1a1;

                // Pure-integer fixed-point 1D orthogonal projection (zero idiv, zero float conversion, zero idx[] array)
                int r0 = q0r << 1 | p0, g0 = q0g << 1 | p0, b0 = q0b << 1 | p0, a0 = q0a << 1 | p0;
                int dr = (q1r << 1 | p1) - r0, dg = (q1g << 1 | p1) - g0, db = (q1b << 1 | p1) - b0, da = (q1a << 1 | p1) - a0;
                int dd = dr * dr + dg * dg + db * db + da * da;
                long hi;
                if (dd == 0) {
                    hi = p1;
                } else {
                    long inv = ((64L << 24) + (dd >>> 1)) / dd;
                    int bias = -(r0 * dr + g0 * dg + b0 * db + a0 * da);
                    int v0 = px[0];
                    int dot0 = (v0 & 255) * dr + ((v0 >>> 8) & 255) * dg + ((v0 >>> 16) & 255) * db + (v0 >>> 24) * da + bias;
                    int t0 = dot0 <= 0 ? 0 : dot0 >= dd ? 64 : (int) ((dot0 * inv + (1L << 23)) >>> 24);
                    int idx0 = W_TO_IDX[t0];
                    hi = ((long) (idx0 & 7) << 1);
                    if (da == 0) {
                        for (int i = 1; i < 16; i++) {
                            int v = px[i];
                            int dot = (v & 255) * dr + ((v >>> 8) & 255) * dg + ((v >>> 16) & 255) * db + bias;
                            int t = dot <= 0 ? 0 : dot >= dd ? 64 : (int) ((dot * inv + (1L << 23)) >>> 24);
                            hi |= (long) W_TO_IDX[t] << (i << 2);
                        }
                    } else {
                        for (int i = 1; i < 16; i++) {
                            int v = px[i];
                            int dot = (v & 255) * dr + ((v >>> 8) & 255) * dg + ((v >>> 16) & 255) * db + (v >>> 24) * da + bias;
                            int t = dot <= 0 ? 0 : dot >= dd ? 64 : (int) ((dot * inv + (1L << 23)) >>> 24);
                            hi |= (long) W_TO_IDX[t] << (i << 2);
                        }
                    }
                    if (idx0 >= 8) {
                        int t;
                        t = q0r; q0r = q1r; q1r = t; t = q0g; q0g = q1g; q1g = t;
                        t = q0b; q0b = q1b; q1b = t; t = q0a; q0a = q1a; q1a = t;
                        t = p0; p0 = p1; p1 = t;
                        hi = (~hi & ~1L) | p1;
                    } else {
                        hi |= p1;
                    }
                }
                long lo = (1L << 6)
                    | ((long) q0r << 7) | ((long) q1r << 14)
                    | ((long) q0g << 21) | ((long) q1g << 28)
                    | ((long) q0b << 35) | ((long) q1b << 42)
                    | ((long) q0a << 49) | ((long) q1a << 56)
                    | ((long) p0 << 63);
                LONG_LE.set(dst, out, lo);
                LONG_LE.set(dst, out + 8, hi);
            }
        }
    }

    private static int clamp7(int v) { return v < 0 ? 0 : Math.min(127, v); }
    private static int sq(int d) { return d * d; }
}

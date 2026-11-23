package pzbutter;

import java.nio.ByteBuffer;

/** Plan 31 phase E helpers (boot and first load). Pure functions; the rewrites that call them are in BootRewrites. */
public final class BootFast {
    private BootFast() {}

    // ---- E7 depthMapFast ----

    private static final ThreadLocal<byte[]> ROW = ThreadLocal.withInitial(() -> new byte[0]);

    /**
     * TileDepthTexture.load's pixel loop: out[x + y * w] = -1 for alpha 0, else blue / 255, from the RGBA page; one bulk get per row. Returns
     * true when every pixel was transparent (the tile's empty flag). Index of pixel (x, y): (top + y) * stride + (left + x) * 4.
     */
    public static boolean depthTile(ByteBuffer rgba, int stride, int left, int top, int w, int h, float[] out) {
        boolean empty = true;
        byte[] row = ROW.get();
        if (row.length < w * 4) ROW.set(row = new byte[w * 4]);
        for (int y = 0; y < h; y++) {
            rgba.get((top + y) * stride + left * 4, row, 0, w * 4);
            int o = y * w;
            for (int x = 0; x < w; x++) {
                int a = row[x * 4 + 3] & 255;
                out[o + x] = a == 0 ? -1.0f : (row[x * 4 + 2] & 255) / 255.0f;
                if (a != 0) empty = false;
            }
        }
        return empty;
    }

    // ---- E8 pngPaethFast ----

    private static int predict(int a, int b, int c) {
        int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    /** PNGDecoder.unfilterPaeth for four bytes per pixel: cur[i] += paeth(left, up, up-left), the left and up-left kept in locals. */
    public static void paeth4(byte[] cur, byte[] prev, int len) {
        for (int i = 1; i <= 4; i++) cur[i] = (byte) (cur[i] + prev[i]);   // stock throws on a row shorter than 5 too
        int a0 = 0, a1 = 0, a2 = 0, a3 = 0, c0 = 0, c1 = 0, c2 = 0, c3 = 0;
        if (len > 4) { a0 = cur[1] & 255; a1 = cur[2] & 255; a2 = cur[3] & 255; a3 = cur[4] & 255; c0 = prev[1] & 255; c1 = prev[2] & 255; c2 = prev[3] & 255; c3 = prev[4] & 255; }
        int i = 5;
        for (; i + 3 < len; i += 4) {
            int b0 = prev[i] & 255, b1 = prev[i + 1] & 255, b2 = prev[i + 2] & 255, b3 = prev[i + 3] & 255;
            a0 = (cur[i] + predict(a0, b0, c0)) & 255; cur[i] = (byte) a0;
            a1 = (cur[i + 1] + predict(a1, b1, c1)) & 255; cur[i + 1] = (byte) a1;
            a2 = (cur[i + 2] + predict(a2, b2, c2)) & 255; cur[i + 2] = (byte) a2;
            a3 = (cur[i + 3] + predict(a3, b3, c3)) & 255; cur[i + 3] = (byte) a3;
            c0 = b0; c1 = b1; c2 = b2; c3 = b3;
        }
        for (; i < len; i++) {   // a partial last pixel
            int a = cur[i - 4] & 255, b = prev[i] & 255, c = prev[i - 4] & 255;
            cur[i] = (byte) (cur[i] + predict(a, b, c));
        }
    }

    private static final class Lut { byte[] palCopy, alphaCopy; int[] rgba; boolean[] ok; }

    private static final ThreadLocal<Lut> LUT = ThreadLocal.withInitial(Lut::new);
    private static final ThreadLocal<byte[]> LINE = ThreadLocal.withInitial(() -> new byte[0]);

    /**
     * PNGDecoder.copyPALtoRGBA: the line's palette indices become RGBA bytes, from a 256-entry table of the (fixed per image) palette, put
     * in one bulk call. alpha null = opaque. false: an index the palette or its alpha table does not cover (stock throws there): nothing written.
     */
    public static boolean palToRgba(ByteBuffer out, byte[] cur, byte[] pal, byte[] alpha) {
        Lut l = LUT.get();
        if (l.rgba == null || !java.util.Arrays.equals(l.palCopy, pal) || !java.util.Arrays.equals(l.alphaCopy, alpha)) {   // the arrays may be reused for the next image
            l.palCopy = pal.clone(); l.alphaCopy = alpha == null ? null : alpha.clone(); l.rgba = new int[256]; l.ok = new boolean[256];
            for (int i = 0; i < 256; i++) {
                boolean ok = i * 3 + 2 < pal.length && (alpha == null || i < alpha.length);
                l.ok[i] = ok;
                if (ok) l.rgba[i] = (pal[i * 3] & 255) << 24 | (pal[i * 3 + 1] & 255) << 16 | (pal[i * 3 + 2] & 255) << 8 | (alpha == null ? 255 : alpha[i] & 255);
            }
        }
        int n = cur.length - 1;
        if (n <= 0) return true;
        byte[] line = LINE.get();
        if (line.length < n * 4) LINE.set(line = new byte[n * 4]);
        for (int i = 0; i < n; i++) {
            int idx = cur[i + 1] & 255;
            if (!l.ok[idx]) return false;
            int v = l.rgba[idx];
            line[4 * i] = (byte) (v >>> 24); line[4 * i + 1] = (byte) (v >>> 16); line[4 * i + 2] = (byte) (v >>> 8); line[4 * i + 3] = (byte) v;
        }
        out.put(line, 0, n * 4);
        return true;
    }
}

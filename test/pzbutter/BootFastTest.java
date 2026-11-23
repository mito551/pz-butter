package pzbutter;

import java.nio.ByteBuffer;

final class BootFastTest {
    private BootFastTest() {}

    static void run() {
        depthTileMatchesStock();
        depthTileAllEmpty();
        paethMatchesStock();
        paletteMatchesStock();
        bootRewrites();
    }

    static boolean stockDepth(ByteBuffer buf, int stride, int left, int top, int w, int h, float[] out) {
        boolean empty = true;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int o = (top + y) * stride + (left + x) * 4;
            int a = buf.get(o + 3) & 255, b = buf.get(o + 2) & 255;
            out[x + y * w] = a == 0 ? -1.0f : b / 255.0f;
            if (a != 0) empty = false;
        }
        return empty;
    }

    static void depthTileMatchesStock() {
        var r = new java.util.Random(3);
        for (int round = 0; round < 300; round++) {
            int pw = 8 + r.nextInt(64), ph = 8 + r.nextInt(64), stride = pw * 4;
            byte[] page = new byte[stride * ph];
            r.nextBytes(page);
            if (r.nextBoolean()) for (int i = 3; i < page.length; i += 4) if (r.nextInt(3) > 0) page[i] = 0;
            int w = 1 + r.nextInt(pw), h = 1 + r.nextInt(ph), left = r.nextInt(pw - w + 1), top = r.nextInt(ph - h + 1);
            ByteBuffer buf = ByteBuffer.wrap(page);
            float[] want = new float[w * h], got = new float[w * h];
            boolean we = stockDepth(buf, stride, left, top, w, h, want), ge = BootFast.depthTile(buf, stride, left, top, w, h, got);
            assert we == ge && java.util.Arrays.equals(want, got) : "round " + round;
        }
    }

    static void depthTileAllEmpty() {
        byte[] page = new byte[16 * 16 * 4];
        float[] out = new float[64];
        assert BootFast.depthTile(ByteBuffer.wrap(page), 64, 4, 4, 8, 8, out);
        for (float f : out) assert f == -1.0f;
        page[(5 * 16 + 5) * 4 + 3] = 7;
        assert !BootFast.depthTile(ByteBuffer.wrap(page), 64, 4, 4, 8, 8, out);
    }

    /** PNGDecoder.unfilterPaeth for bytesPerPixel 4, from its bytecode. */
    static void stockPaeth(byte[] cur, byte[] prev) {
        int bpp = 4, i = 1;
        for (; i <= bpp; i++) cur[i] = (byte) (cur[i] + prev[i]);
        int len = cur.length;
        for (; i < len; i++) {
            int a = cur[i - bpp] & 255, b = prev[i] & 255, c = prev[i - bpp] & 255;
            int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
            if (pa <= pb && pa <= pc) c = a; else if (pb <= pc) c = b;
            cur[i] = (byte) (cur[i] + (byte) c);
        }
    }

    static void paethMatchesStock() {
        var r = new java.util.Random(4);
        for (int round = 0; round < 5000; round++) {
            int len = 5 + r.nextInt(200);
            byte[] a = new byte[len], p = new byte[len];
            r.nextBytes(a); r.nextBytes(p);
            byte[] b = a.clone();
            stockPaeth(a, p);
            BootFast.paeth4(b, p, len);
            assert java.util.Arrays.equals(a, b) : "len " + len;
        }
        boolean threw = false;
        try { BootFast.paeth4(new byte[3], new byte[3], 3); } catch (ArrayIndexOutOfBoundsException e) { threw = true; }
        assert threw : "a row shorter than 5 fails like stock";
    }

    static void paletteMatchesStock() {
        var r = new java.util.Random(5);
        for (int round = 0; round < 2000; round++) {
            byte[] pal = new byte[3 * (1 + r.nextInt(256))];
            r.nextBytes(pal);
            byte[] alpha = r.nextBoolean() ? null : new byte[1 + r.nextInt(pal.length / 3)];
            if (alpha != null) r.nextBytes(alpha);
            int n = 1 + r.nextInt(100);
            byte[] cur = new byte[n + 1];
            int max = Math.min(pal.length / 3, alpha == null ? 256 : alpha.length);
            for (int i = 1; i <= n; i++) cur[i] = (byte) r.nextInt(max);
            ByteBuffer want = ByteBuffer.allocate(4 * n), got = ByteBuffer.allocate(4 * n);
            for (int i = 1; i < cur.length; i++) {
                int idx = cur[i] & 255;
                want.put(pal[idx * 3]).put(pal[idx * 3 + 1]).put(pal[idx * 3 + 2]).put(alpha == null ? (byte) -1 : alpha[idx]);
            }
            assert BootFast.palToRgba(got, cur, pal, alpha) && java.util.Arrays.equals(want.array(), got.array()) : "round " + round;
        }
        // an index past the alpha table: stock throws, so the fast path writes nothing and declines
        ByteBuffer out = ByteBuffer.allocate(16);
        assert !BootFast.palToRgba(out, new byte[] {0, 5}, new byte[30], new byte[2]) && out.position() == 0;
    }

    static void bootRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.depthLoad(FastTest.bytes(BootRewrites.TDT + ".class"), cl);
        assert a != null : "depthLoad found no loop end"; assert ZombieMemoTest.verified(a) : "depthLoad fails the verifier";
        byte[] b = BootRewrites.paeth(FastTest.bytes(BootRewrites.PNG + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.palette(FastTest.bytes(BootRewrites.PNG + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        assert BootRewrites.depthLoad(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }
}

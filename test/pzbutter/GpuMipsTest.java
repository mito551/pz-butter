package pzbutter;

import java.nio.ByteBuffer;

import pzbutter.GpuMips;

/** texMipsGpu's CPU reference: the chain mips.comp builds on the graphics card (docs/specs/PZViewpointOptimizer.md B1/U6b). */
final class GpuMipsTest {
    static void run() {
        // premultiply: the game's performPreMultipliedAlpha rounding (c*a)/255, floor
        byte[] one = texel(200, 100, 50, 128);
        byte[] pre = GpuMips.reference(one, 1, 1, 1)[0];
        check(pre[0] == 100 && pre[1] == 50 && pre[2] == 25 && (pre[3] & 255) == 128, "premultiplied base level");

        // 2x2: one opaque red texel, three transparent -> mip 1 texel (63, 0, 0, 255): max alpha, premultiplied colour averaged (stock truncates)
        byte[] two = new byte[2 * 2 * 4];
        put(two, 0, 255, 0, 0, 255);   // opaque red
        byte[][] chain = GpuMips.reference(two, 2, 2, 2);
        byte[] m1 = chain[1];
        check(m1.length == 4 && m1[0] == 63 && m1[1] == 0 && m1[2] == 0 && (m1[3] & 255) == 255, "2x2 mip 1");

        // 16x16, columns 0-11 opaque, 12-15 transparent; each mip is built from the one above it
        byte[] grid = new byte[16 * 16 * 4];
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++)
                put(grid, (y * 16 + x) * 4, x < 12 ? 20 : 0, 30, 40, x < 12 ? 255 : 0);
        byte[][] g = GpuMips.reference(grid, 16, 16, 5);
        // mips 1 and 2 keep a hard edge
        int a15 = g[1][0 * 8 * 4 + 5 * 4 + 3] & 255, a16 = g[1][0 * 8 * 4 + 6 * 4 + 3] & 255;
        check(a15 == 255 && a16 == 0, "mip 1 keeps the hard edge: col 5 " + a15 + ", col 6 " + a16);
        // mip 2 (4x4): col 3 covers mip 1 cols 6 and 7 -> still 0 (max alpha)
        int a2c3 = g[2][0 * 4 * 4 + 3 * 4 + 3] & 255;
        check(a2c3 == 0, "mip 2 keeps the edge too: " + a2c3);
        // mip 3 (2x2): left column alpha 255, right column alpha 127 (stock truncates the average of mip 2 columns 2 and 3)
        int a3l = g[3][0 * 2 * 4 + 3] & 255, a3r = g[3][1 * 4 + 3] & 255;
        check(a3l == 255 && a3r == 127, "mip 3 averages: left " + a3l + ", right " + a3r);
        System.out.println("GpuMipsTest ok");
    }

    private static byte[] texel(int... c) {
        return new byte[] {(byte) c[0], (byte) c[1], (byte) c[2], (byte) c[3]};
    }

    private static void put(byte[] dst, int off, int r, int g, int b, int a) {
        dst[off] = (byte) r; dst[off + 1] = (byte) g; dst[off + 2] = (byte) b; dst[off + 3] = (byte) a;
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private GpuMipsTest() {}
}

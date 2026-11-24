import java.util.*;
public class Test {
    static final Impl.Depth D = new Impl.Depth() {
        public float square(int cx, int cy, float x, float y, float z) { return (cx * 3 - cy) * 0.0123f + x * 0.00037f - y * 0.00051f + z * 0.0029f; }
        public float chunk(int a, int b, int c, int d, int l) { return ((a - c) + (b - d)) * 0.00461f - (l & ~1) * 0.0029f; }
    };

    /** The reference: the description in Impl.patch, written plainly. */
    static void ref(float[] blk, int n, float[][] xs, float[][] ys, int[][] cols, int[] sx, int[] sy, int[] sz, float jx, float jy, float jsx, float jsy,
                    int camX, int camY, int camCX, int camCY, boolean caching, boolean noLight, boolean depth, int wx, int wy) {
        for (int s = 0; s < n; s++) for (int v = 0; v < 4; v++) {
            int at = s * 32 + v * 8;
            float cx = (v == 2 || v == 3) ? 1f : 0f, cy = (v == 1 || v == 2) ? 1f : 0f;
            float fx = cx + jsx, fy = cy + jsy;
            blk[at + 4] = xs[s][v] + jx;
            blk[at + 5] = ys[s][v] + jy;
            blk[at + 6] = noLight ? Float.intBitsToFloat(-1) : Float.intBitsToFloat(cols[s][v]);
            if (depth) {
                float z = D.square(camX, camY, (float) sx[s] + fx, (float) sy[s] + fy, (float) sz[s]) - 1.0E-4f;
                if (caching) z = z - D.chunk(camCX, camCY, wx, wy, sz[s]);
                blk[at + 7] = z;
            }
            if (caching && Math.floorMod(sx[s], 8) == 0 && fx == 0.0f) { blk[at + 4] -= 2.0f; blk[at + 5] -= 1.0f; }
        }
    }

    public static void main(String[] a) {
        Random r = new Random(3);
        for (int round = 0; round < 400; round++) {
            int n = round % 9 == 0 ? 0 : 1 + r.nextInt(64);
            float[][] xs = new float[n][4], ys = new float[n][4]; int[][] cols = new int[n][4];
            int[] sx = new int[n], sy = new int[n], sz = new int[n];
            for (int s = 0; s < n; s++) {
                for (int v = 0; v < 4; v++) { xs[s][v] = r.nextFloat() * 200 - 50; ys[s][v] = r.nextFloat() * 200 - 50; cols[s][v] = r.nextInt(); }
                sx[s] = r.nextInt(5) == 0 ? 8 * (r.nextInt(20) - 5) : r.nextInt(400) - 100; sy[s] = r.nextInt(400) - 100; sz[s] = r.nextInt(8);
            }
            float jx = r.nextFloat() - 0.5f, jy = r.nextFloat() - 0.5f, jsx = r.nextInt(3) == 0 ? 0f : r.nextFloat() - 0.5f, jsy = r.nextFloat() - 0.5f;
            int camX = r.nextInt(400) - 100, camY = r.nextInt(400) - 100, camCX = camX >> 3, camCY = camY >> 3, wx = r.nextInt(50), wy = r.nextInt(50);
            boolean caching = r.nextBoolean(), noLight = r.nextInt(4) == 0, depth = r.nextInt(3) != 0;
            float[] want = new float[Math.max(1, n) * 32], got = new float[Math.max(1, n) * 32];
            for (int i = 0; i < want.length; i++) want[i] = got[i] = (i % 8 < 4) ? r.nextFloat() : 12345f + i;   // slots 0..3 and untouched depth stay as they were
            ref(want, n, xs, ys, cols, sx, sy, sz, jx, jy, jsx, jsy, camX, camY, camCX, camCY, caching, noLight, depth, wx, wy);
            Impl.patch(got, n, xs, ys, cols, sx, sy, sz, jx, jy, jsx, jsy, camX, camY, camCX, camCY, caching, noLight, depth, wx, wy, D);
            for (int i = 0; i < want.length; i++)
                if (Float.floatToRawIntBits(want[i]) != Float.floatToRawIntBits(got[i])) throw new AssertionError("round " + round + " slot " + i + ": want " + want[i] + " got " + got[i]);
        }
        System.out.println("ok");
    }
}

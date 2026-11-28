import java.util.*;
public class Bench {
    static float sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(1);
        int n = 64;
        float[][] xs = new float[n][4], ys = new float[n][4]; int[][] cols = new int[n][4]; int[] sx = new int[n], sy = new int[n], sz = new int[n];
        for (int s = 0; s < n; s++) { for (int v = 0; v < 4; v++) { xs[s][v] = r.nextFloat() * 100; ys[s][v] = r.nextFloat() * 100; cols[s][v] = r.nextInt(); } sx[s] = 8 * (s & 7); sy[s] = 8 * (s >> 3); sz[s] = 0; }
        float[] blk = new float[n * 32];
        for (int w = 0; w < 6; w++) { run(blk, n, xs, ys, cols, sx, sy, sz, true, false, 20000); run(blk, n, xs, ys, cols, sx, sy, sz, false, false, 20000); run(blk, n, xs, ys, cols, sx, sy, sz, true, true, 20000); }
        report("depth_fresh", blk, n, xs, ys, cols, sx, sy, sz, true, false);
        report("depth_kept", blk, n, xs, ys, cols, sx, sy, sz, false, false);
        report("caching_depth", blk, n, xs, ys, cols, sx, sy, sz, true, true);
    }
    static void report(String name, float[] blk, int n, float[][] xs, float[][] ys, int[][] cols, int[] sx, int[] sy, int[] sz, boolean depth, boolean caching) {
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = run(blk, n, xs, ys, cols, sx, sy, sz, depth, caching, 60000);
        System.out.println("scenario=" + name + " ns_per_batch=" + (median(t) / 60000.0));
    }
    static long run(float[] blk, int n, float[][] xs, float[][] ys, int[][] cols, int[] sx, int[] sy, int[] sz, boolean depth, boolean caching, int reps) {
        Impl.Depth d = Test.D;
        long t = System.nanoTime();
        for (int i = 0; i < reps; i++) Impl.patch(blk, n, xs, ys, cols, sx, sy, sz, 0.25f + (i & 3) * 0.001f, -0.5f, 0.125f, 0f, 100 + (i & 1), 80, 12, 10, caching, false, depth, 3, 4, d);
        sink += blk[7];
        return System.nanoTime() - t;
    }
}

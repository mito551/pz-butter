package pzbutter;

import java.util.Arrays;

/** Plan 27 Task 3 gate: IsoDepthHelper.getSquareDepthData against PuddleDepth.square. 10 warm-up rounds, 9 measured, median ns per call. */
public final class PuddleDepthBench {
    static final int CALLS = 20_000_000, WARM = 10, RUNS = 9;
    static float sinkStock, sinkFast;

    public static void main(String[] a) {
        double[] stock = new double[RUNS], fast = new double[RUNS];
        float s1 = 0, s2 = 0;
        for (int r = -WARM; r < RUNS; r++) {
            long t0 = System.nanoTime();
            float sum = 0;
            for (int i = 0; i < CALLS; i++) {
                int camX = 8000 + (i & 63), camY = 9000 + (i >> 6 & 63);
                float x = camX + (i & 15) + 0.25f, y = camY - (i & 7) + 0.5f, z = i & 3;
                sum += zombie.iso.IsoDepthHelper.getSquareDepthData(camX, camY, x, y, z).depthStart;
            }
            long t1 = System.nanoTime();
            float sum2 = 0;
            for (int i = 0; i < CALLS; i++) {
                int camX = 8000 + (i & 63), camY = 9000 + (i >> 6 & 63);
                float x = camX + (i & 15) + 0.25f, y = camY - (i & 7) + 0.5f, z = i & 3;
                sum2 += PuddleDepth.square(camX, camY, x, y, z);
            }
            long t2 = System.nanoTime();
            if (r >= 0) {
                stock[r] = (t1 - t0) / (double) CALLS; fast[r] = (t2 - t1) / (double) CALLS;
                sinkStock = sum; sinkFast = sum2;
            }
        }
        if (sinkStock != sinkFast) { System.out.printf("SUMS DIFFER: %.6f vs %.6f%n", sinkStock, sinkFast); return; }
        Arrays.sort(stock); Arrays.sort(fast);
        double s = stock[RUNS / 2], f = fast[RUNS / 2];
        System.out.printf("getSquareDepthData stock %.2f ns, PuddleDepth.square %.2f ns (median of %d, %.1f%% faster, sum %.6f)%n", s, f, RUNS, (s - f) / s * 100, sinkFast);
    }
}

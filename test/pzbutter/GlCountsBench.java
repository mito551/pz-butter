package pzbutter;

import java.util.Arrays;

/** Median ns per guarded increment, guard off and on. Run: java -cp build/test-classes:... pzbutter.GlCountsBench */
public final class GlCountsBench {
    private GlCountsBench() {}

    static long round(int n) {
        long t0 = System.nanoTime();
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (GlCounts.guard.on) GlCounts.C[k]++;
            if (++k == GlCounts.N) k = 0;
        }
        return System.nanoTime() - t0;
    }

    static double median(boolean on) {
        GlCounts.guard.on = on;
        for (int i = 0; i < 20; i++) round(5_000_000);
        long[] r = new long[9];
        for (int i = 0; i < r.length; i++) r[i] = round(50_000_000);
        Arrays.sort(r);
        return r[r.length / 2] / 50_000_000.0;
    }

    public static void main(String[] a) {
        System.out.printf("guard off: %.3f ns/inc%n", median(false));
        System.out.printf("guard on:  %.3f ns/inc%n", median(true));
    }
}

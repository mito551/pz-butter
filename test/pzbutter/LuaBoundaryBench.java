package pzbutter;

import java.util.Arrays;

/**
 * Median ns per {@link LuaBoundary#count} call.
 * Run (after ./build.sh): java -cp build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar pzbutter.LuaBoundaryBench
 * 9 rounds of 20,000,000 count calls over 300 distinct objects, a frameEnd every 2000 calls.
 * A: guard off (one volatile read). B: guard on, table filled.
 */
public final class LuaBoundaryBench {
    private LuaBoundaryBench() {}

    static long round(Object[] callers, int n, boolean on) {
        LuaBoundary.resetForTest();
        LuaBoundary.guard.on = on;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            LuaBoundary.count(callers[i % callers.length]);
            if ((i % 2000) == 1999) LuaBoundary.frameEnd();
        }
        LuaBoundary.frameEnd();
        long elapsed = System.nanoTime() - t0;
        LuaBoundary.resetForTest();
        return elapsed;
    }

    static double median(long[] r, long calls) {
        Arrays.sort(r);
        return r[r.length / 2] / (double) calls;
    }

    public static void main(String[] a) {
        Object[] callers = new Object[300];
        for (int i = 0; i < callers.length; i++) callers[i] = new Object();
        for (int i = 0; i < 3; i++) {
            round(callers, 2_000_000, false);
            round(callers, 2_000_000, true);
        }
        long[] off = new long[9];
        long[] on = new long[9];
        for (int i = 0; i < off.length; i++) {
            off[i] = round(callers, 20_000_000, false);
            on[i] = round(callers, 20_000_000, true);
        }
        System.out.printf("guard off %.3f ns/call%n", median(off, 20_000_000));
        System.out.printf("guard on  %.3f ns/call%n", median(on, 20_000_000));
    }
}

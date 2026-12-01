package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * Frame intervals over a sliding window (OWN 2.1). The main thread stores each interval into a ring of 8192; any other thread reads
 * the newest n by copying and sorting. One array store and one release store per frame, no allocation.
 */
final class FrameWindow {
    private FrameWindow() {}

    static final int RING = 8192;
    private static final long MAX_NS = 5_000_000_000L;

    /** Intervals in whole microseconds (5 s fits an int). */
    private static final int[] ring = new int[RING];
    /** Written only by the producer through COUNT.setRelease; read through COUNT.getAcquire. */
    private static long count;
    private static final VarHandle COUNT;

    static {
        try {
            COUNT = MethodHandles.lookup().findStaticVarHandle(FrameWindow.class, "count", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    record Stats(int frames, double avgMs, double p50Ms, double p95Ms, double p99Ms, double worstMs, double low1Ms, double p90Ms) {}

    /** Main thread. Values <= 0 or > 5 s are dropped. */
    static void add(long intervalNs) {
        if (Long.compareUnsigned(intervalNs - 1, MAX_NS - 1) > 0) return;
        long c = count;
        ring[(int) (c & (RING - 1))] = (int) (intervalNs / 1000);
        COUNT.setRelease(c + 1);
    }

    static long count() { return (long) COUNT.getAcquire(); }

    static void resetForTest() { count = 0; }

    /** Statistics over the newest min(n, available) samples; frames == 0 gives NaN fields. A writer racing the copy can tear at most the oldest samples. */
    static Stats last(int n) {
        long c = (long) COUNT.getAcquire();
        int m = (int) Math.min(Math.min(n, RING), c);
        if (m <= 0) return new Stats(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        int[] a = new int[m];
        for (int i = 0; i < m; i++) a[i] = ring[(int) ((c - m + i) & (RING - 1))];
        Arrays.sort(a);
        long sum = 0;
        for (int v : a) sum += v;
        int tail = Math.max(1, (int) Math.ceil(m * 0.01));
        long low = 0;
        for (int i = m - tail; i < m; i++) low += a[i];
        return new Stats(m, sum / (double) m / 1e3, q(a, 0.50), q(a, 0.95), q(a, 0.99), a[m - 1] / 1e3, low / (double) tail / 1e3, q(a, 0.90));
    }

    private static double q(int[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))] / 1e3;
    }
}

package pzbutter;

import java.util.Arrays;

/**
 * Frame intervals over a sliding window (OWN 2.1). The main thread stores each interval into a ring of 8192; any other thread reads
 * the newest n by copying and sorting. One array store and one volatile write per frame, no allocation.
 */
final class FrameWindow {
    private FrameWindow() {}

    static final int RING = 8192;
    private static final long MAX_NS = 5_000_000_000L;

    private static final long[] ring = new long[RING];
    private static volatile long count;

    record Stats(int frames, double avgMs, double p50Ms, double p95Ms, double p99Ms, double worstMs, double low1Ms) {}

    /** Main thread. Values <= 0 or > 5 s are dropped. */
    static void add(long intervalNs) {
        if (intervalNs <= 0 || intervalNs > MAX_NS) return;
        long c = count;
        ring[(int) (c & (RING - 1))] = intervalNs;
        count = c + 1;
    }

    static long count() { return count; }

    static void resetForTest() { count = 0; }

    /** Statistics over the newest min(n, available) samples; frames == 0 gives NaN fields. A writer racing the copy can tear at most the oldest samples. */
    static Stats last(int n) {
        long c = count;
        int m = (int) Math.min(Math.min(n, RING), c);
        if (m <= 0) return new Stats(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        long[] a = new long[m];
        for (int i = 0; i < m; i++) a[i] = ring[(int) ((c - m + i) & (RING - 1))];
        Arrays.sort(a);
        double sum = 0;
        for (long v : a) sum += v;
        int tail = Math.max(1, (int) Math.ceil(m * 0.01));
        double low = 0;
        for (int i = m - tail; i < m; i++) low += a[i];
        return new Stats(m, sum / m / 1e6, q(a, 0.50), q(a, 0.95), q(a, 0.99), a[m - 1] / 1e6, low / tail / 1e6);
    }

    private static double q(long[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))] / 1e6;
    }
}

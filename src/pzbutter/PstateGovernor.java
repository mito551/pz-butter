package pzbutter;

/**
 * gpuPstateCtx governor (Plan 33 H2). A ladder of stable pstates, lowest power first (MIN_SCLK, STANDARD, PEAK), above "auto" (no pstate asked).
 * Once a second it is given the p90 GPU time of the last second against the frame interval:
 * - uncapped, a loading screen or VRR: auto (never below the driver's own choice there);
 * - p90 above 85 % of the interval: one rung up at once; if that rung was only just stepped down from, the rung below is marked failed and
 *   must wait 6, then 12, 24 ... 64 windows before it is tried again;
 * - p90 below 55 % of the interval for CALM windows in a row: one rung down, but only if the slowdown measured on the last visit to that rung
 *   (the p90 there against the p90 here, 1.6 when never visited) still fits under the 85 % line.
 * Pure state machine: the caller reads the GPU, applies the rung and owns the clock.
 */
final class PstateGovernor {
    /** amdgpu AMDGPU_CTX_STABLE_PSTATE_* values by rung; index -1 is auto (NONE = 0). */
    static final int[] PSTATE = { 2, 1, 4 };   // MIN_SCLK, STANDARD, PEAK
    static final double UP = 0.85, DOWN = 0.55, UNKNOWN_SLOWDOWN = 1.6;
    static final int CALM = 3, PROBE_WINDOWS = 4, BACKOFF_MAX = 64;

    int rung = -1;                         // -1: auto
    private int calm;
    private int sinceDown = Integer.MAX_VALUE;
    private final int[] wait = new int[PSTATE.length];       // windows left before the rung may be tried again
    private final int[] backoff = new int[PSTATE.length];    // the next wait of each rung
    private final double[] slowdown = new double[PSTATE.length];   // p90 at the rung / p90 one rung above, 0 = never seen
    private double p90Above;               // the p90 of the window before the last step down
    private int lastDownTo = -1;

    /** The rung for the next second (-1 = auto). */
    int next(double p90Ms, double intervalMs, boolean uncapped, boolean loading, boolean vrr) {
        for (int i = 0; i < wait.length; i++) if (wait[i] > 0) wait[i]--;
        if (uncapped || loading || vrr || intervalMs <= 0 || p90Ms < 0) { calm = 0; rung = -1; sinceDown = Integer.MAX_VALUE; return rung; }
        if (rung < 0) { rung = 1; calm = 0; return rung; }            // from auto: start in the middle
        if (sinceDown != Integer.MAX_VALUE) {
            sinceDown++;
            if (rung == lastDownTo && p90Above > 0) slowdown[rung] = p90Ms / p90Above;   // what the lower rung really costs
        }
        if (p90Ms > UP * intervalMs) {
            if (rung == lastDownTo && sinceDown <= PROBE_WINDOWS) {   // the rung just tried did not hold: wait longer before the next try
                backoff[rung] = backoff[rung] == 0 ? 2 * CALM : Math.min(BACKOFF_MAX, backoff[rung] * 2);
                wait[rung] = backoff[rung];
            }
            if (rung < PSTATE.length - 1) rung++;
            calm = 0;
            sinceDown = Integer.MAX_VALUE;
            return rung;
        }
        if (p90Ms < DOWN * intervalMs) calm++; else calm = 0;
        if (calm >= CALM && rung > 0 && wait[rung - 1] == 0) {
            double s = slowdown[rung - 1] > 0 ? slowdown[rung - 1] : UNKNOWN_SLOWDOWN;
            if (p90Ms * s < UP * intervalMs) {
                p90Above = p90Ms;
                lastDownTo = --rung;
                sinceDown = 0;
                calm = 0;
            }
        }
        return rung;
    }

    /** The caller raised the rung itself (the feed-forward saw a heavy frame coming): follow it, and a rung just stepped down from did not hold. */
    void forceUp() {
        if (rung >= 0 && rung < PSTATE.length - 1) {
            if (rung == lastDownTo && sinceDown <= PROBE_WINDOWS) { backoff[rung] = backoff[rung] == 0 ? 2 * CALM : Math.min(BACKOFF_MAX, backoff[rung] * 2); wait[rung] = backoff[rung]; }
            rung++;
            calm = 0;
            sinceDown = Integer.MAX_VALUE;
        }
    }

    /** The p90 of the newest n samples of a ring (the ring's length a power of two, count = samples ever written). */
    static double p90(float[] ring, long count) {
        int n = (int) Math.min(count, ring.length);
        if (n == 0) return -1;
        float[] a = new float[n];
        for (int i = 0; i < n; i++) a[i] = ring[(int) ((count - 1 - i) & (ring.length - 1))];
        java.util.Arrays.sort(a);
        return a[(int) Math.min(n - 1, Math.ceil(0.9 * n) - 1)];
    }
}

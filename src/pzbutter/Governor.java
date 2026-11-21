package pzbutter;

/**
 * qualityGovernor: when the frame rate misses the target, step down the vanilla quality options in tiers; step back up when
 * there is room. Pure: p95 and p99 in, a tier out. Run once per second of wall time on the game thread.
 */
final class Governor {
    private Governor() {}

    static final double[] BLOOD = {1.00, 0.75, 0.50, 0.25, 0.25, 0.00};
    static final int[] PUDDLES_ADD = {0, 1, 1, 2, 2, 3};
    static final int[] SKY_ADD = {0, 0, 0, 1, 1, 1};
    static final boolean[] REFLECTIONS_OFF = {false, false, false, true, true, true};

    static final int TIERS = 6;
    static final int HOLD_MS = 3000;

    /** The governor's memory between seconds: the tier, how many windows leaned each way, and the last tier that failed. */
    static final class State {
        int tier;
        int down;
        int up;
        long holdUntilMs;
        int failedTier = -1;   // the tier a step down left behind: going back needs a clear margin, not a lucky window
    }

    /**
     * The frame budget: the slowest of the target, the display's refresh and the game's cap. Unknown quantities (0) do not
     * constrain. 15 fps is the floor, so a nonsense target can never ask for less than that.
     */
    static double budgetMs(int targetFps, double refreshHz, int capFps) {
        double fps = Math.max(15, targetFps);
        if (refreshHz > 0) fps = Math.min(fps, refreshHz);
        if (capFps > 0) fps = Math.min(fps, capFps);
        return 1000.0 / fps;
    }

    /** One second's decision: p95 and p99 against the budget, nothing else. Returns the tier to be at (0-5). */
    static int step(State s, double p95, double p99, double budgetMs, long nowMs) {
        if (nowMs < s.holdUntilMs || Double.isNaN(p95)) return s.tier;
        int before = s.tier;
        if (p95 > 1.18 * budgetMs) {
            s.down++;
            s.up = 0;
            if (s.tier < TIERS - 1) {
                if (p95 > 1.25 * budgetMs && !Double.isNaN(p99) && p99 > 2.5 * budgetMs) s.tier = Math.min(TIERS - 1, s.tier + 2);
                else if (s.down >= 2) s.tier++;
            }
        } else if (p95 <= 1.05 * budgetMs && (Double.isNaN(p99) || p99 <= 1.30 * budgetMs)) {
            // Climbing back into a tier that already failed has to clear a wider margin, or two adjacent tiers
            // alternate for the whole session and the picture flips every few seconds.
            boolean retry = s.tier - 1 == s.failedTier;
            int needUp = retry ? 6 : 3;
            double needP95 = retry ? 0.92 * budgetMs : 1.05 * budgetMs;
            if (p95 <= needP95) s.up++;
            s.down = 0;
            if (s.up >= needUp && s.tier > 0) s.tier--;
        } else {
            s.down = 0;
            s.up = 0;
        }
        if (s.tier != before) {
            if (s.tier > before) s.failedTier = before;   // the tier we are leaving is the one that did not hold
            s.down = 0;
            s.up = 0;
            s.holdUntilMs = nowMs + HOLD_MS;
        }
        return s.tier;
    }

    static boolean shouldRun(boolean enabled, boolean paused, boolean hasPlayer, long msSinceGameStart) {
        return enabled && !paused && hasPlayer && msSinceGameStart >= 10_000;
    }
}

package pzbutter;

/**
 * SquareScheduler: the per-frame drain budget. It follows the shortest native frame so the drain never spends the
 * game's own headroom, steps down fast and up slow, and folds the queue while the world is paused or fresh.
 */
final class SquareScheduler {
    /** Frames per floor bucket: the shortest native frame over the last two minutes sets the ceiling. */
    static final int BUCKET_FRAMES = 60;
    /** ms over the target that counts as a slow frame. */
    static final double OVERSHOOT_MS = 1.5;
    /** ms added above the shortest native frame: the drain may never aim closer than this to it. */
    static final double FLOOR_TOLERANCE_MS = 1.0;
    /** ms the drain may spend per frame while paused: one playing frame, so leaving the map does not hitch. */
    static final double PAUSED_CAP_MS = 8;

    private double budget;
    private double minA = Double.POSITIVE_INFINITY, minB = Double.POSITIVE_INFINITY;
    private int count;
    private double f1 = Double.NaN, f2 = Double.NaN, f3 = Double.NaN;

    /** A native frame that ran no drain of ours: the shortest of the last two image buckets is the floor. */
    void observe(double nativeMs) {
        if (nativeMs < minA) minA = nativeMs;
        if (++count >= BUCKET_FRAMES) { minB = minA; minA = Double.POSITIVE_INFINITY; count = 0; }
    }

    double floor() { return Math.min(minA, minB); }

    /** The frame time the drain may aim for: the player's choice, never closer than the floor. */
    double target(double minFps) {
        double t = minFps > 0 ? 1000.0 / minFps : 0;
        double f = floor();
        if (f != Double.POSITIVE_INFINITY && f + FLOOR_TOLERANCE_MS > t) t = f + FLOOR_TOLERANCE_MS;
        return t;
    }

    /**
     * The budget for this frame. Paused or outside a world it returns the paused cap without touching the control
     * loop: the map screen keeps drawing, and a catch-up there froze the game in the Lua version.
     */
    double budget(boolean paused, boolean inGame, double lastFrameMs, int arrivals,
                  double minFps, double maxBudgetMs, int arrivalGate) {
        if (!inGame || paused) return Math.min(maxBudgetMs, PAUSED_CAP_MS);
        if (!Double.isNaN(lastFrameMs)) {
            f3 = f2;
            f2 = f1;
            f1 = lastFrameMs;
            double typical = typical();
            if (typical > target(minFps) + OVERSHOOT_MS) budget = Math.max(0, budget - maxBudgetMs / 4);
            else budget = Math.min(maxBudgetMs, budget + maxBudgetMs / 8);
        }
        // a burst of arrivals is the player moving into fresh ground: spend nothing this frame, keep the budget
        if (arrivals >= arrivalGate) return 0;
        return budget;
    }

    /** The three-frame typical: the minimum of the present samples, so one slow frame lowers the budget once. */
    double typical() {
        double t = Double.POSITIVE_INFINITY;
        if (!Double.isNaN(f1) && f1 < t) t = f1;
        if (!Double.isNaN(f2) && f2 < t) t = f2;
        if (!Double.isNaN(f3) && f3 < t) t = f3;
        return t;
    }

    void reset() {
        budget = 0;
        minA = Double.POSITIVE_INFINITY;
        minB = Double.POSITIVE_INFINITY;
        count = 0;
        f1 = f2 = f3 = Double.NaN;
    }
}

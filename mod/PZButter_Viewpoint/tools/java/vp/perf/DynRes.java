package vp.perf;

/** G5: dynamic resolution controller (pure; hooks wire it in Task 16). Held: -Dpzbutter.vp.dynamicRes=true. */
public final class DynRes {
    private DynRes() {}

    static final Gate gate = Gate.gap("dynamicRes");

    static final int[] TIERS = {100, 85, 75, 67};

    /** False by default = frame-gen safe: an upscaler or frame generation locks the controller at 100 %. */
    static boolean frameGenUnsafe() { return Boolean.getBoolean("pzbutter.vp.dynamicResFrameGenUnsafe"); }

    static boolean locked(boolean iris, int upscaler, boolean frameGen, boolean frameGenSafe) {
        return iris || (frameGenSafe && (upscaler != 0 || frameGen));
    }

    static float effective(float userScale, int pct) {
        float c = pct / 100.0f;
        return Math.min(userScale, c);
    }

    /** One decision per sampling window. */
    static final class Controller {
        int pct = 100;
        private boolean pendingVerify;
        private long blockedUntil;
        private int hotStreak, coolStreak;
        private int prevPct;
        private double prevGpu = Double.NaN, prevMedian;

        int step(Feed.Window w, int gpuTier, boolean locked, long nowMs) {
            if (locked) { pct = 100; pendingVerify = false; return pct; }
            double budget = w.budgetMs();
            double target = 1000.0 / budget;
            double fps = 1000.0 / w.p50Ms();
            double gpu = w.gpuMs();
            boolean gpuOk = !Double.isNaN(gpu);
            boolean boundGpu = w.bound() == Feed.GPU || w.bound() == Feed.BALANCED;
            boolean hot = (gpuOk && gpu > 0.94 * budget) || (boundGpu && fps < 0.92 * target);
            boolean cool = (!gpuOk || gpu < 0.72 * budget) && fps > 1.08 * target && w.maxMs() < 20;
            int floor = gpuTier <= 1 ? 67 : 75;
            if (pendingVerify) {
                pendingVerify = false;
                boolean ok = (gpuOk && gpu <= 0.94 * prevGpu) || w.p50Ms() <= 0.95 * prevMedian;
                if (ok) { hotStreak = 0; coolStreak = 0; return pct; }
                pct = prevPct;
                hotStreak = 0; coolStreak = 0;
                blockedUntil = nowMs + 30_000;
                return pct;
            }
            if (nowMs < blockedUntil) { hotStreak = 0; coolStreak = 0; return pct; }
            if (hot) {
                if (++hotStreak < 2) return pct;
                hotStreak = 0; coolStreak = 0;
                int next = neighbour(pct, 1);
                if (next >= floor && next != pct) {
                    prevPct = pct;
                    prevGpu = gpu;
                    prevMedian = w.p50Ms();
                    pct = next;
                    pendingVerify = true;
                }
                return pct;
            }
            if (cool && ++coolStreak >= 6) {
                coolStreak = 0; hotStreak = 0;
                pct = neighbour(pct, -1);
            }
            return pct;
        }

        /** Next entry in TIERS: +1 = down, -1 = up; clamped at the ends. */
        private static int neighbour(int value, int dir) {
            for (int i = 0; i < TIERS.length; i++) {
                if (TIERS[i] != value) continue;
                int j = Math.max(0, Math.min(TIERS.length - 1, i + dir));
                return TIERS[j];
            }
            return 100;
        }
    }
}

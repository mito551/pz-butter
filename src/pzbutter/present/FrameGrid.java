package pzbutter;

/**
 * Frame clock snapped to the frame grid (SPEC Plan 10b Task 6, frameClockSmooth).
 * Each frame within 20 % of a whole number of grid periods steps exactly that many; any other frame keeps its measured time. The
 * difference to real time is carried. The grid's period is learned (Plan 33 F2: a 59.94 Hz panel reports 60): a PI loop on the carry
 * moves each step by at most 1 % of a period (phase) and the learned period within 2 % of the nominal one (rate); a carry beyond two
 * periods is caught up at once.
 */
public final class FrameGrid {
    public static final Guard guard = new Guard("frameClockSmooth");
    private FrameGrid() {}

    // carry (real minus simulated time), seconds, game thread only
    static double carry;
    static double period;      // learned, seconds
    private static long nominalNs;
    /** Critically damped at about 100 frames: PHASE / (2 * sqrt(RATE)) = 1. */
    private static final double PHASE = 0.02, RATE = 0.0001;
    static final int RING = 4096;
    static final float[] stockRel = new float[RING];
    static final float[] snapRel = new float[RING];
    static int ringPos;
    static int ringCount;
    static float stockPrev = -1f;
    static float snapPrev = -1f;
    static float maxCarryMs;

    static void init() {
        try {
            predict = Settings.enabled && "clock".equals(Settings.mode("presentPacing"));
            guard.on = predict || Settings.enabled && Settings.flag("frameClockSmooth");
        } catch (Throwable t) { guard.fail(t); guard.on = false; }
    }

    // presentPacing=clock (Plan 33 F1 beat): the clock is paced instead of the swap. Every game frame is presented once, so the
    // predicted present-to-present interval is learned from the game's own frame times. Game thread only.
    static boolean predict;
    private static double predicted;

    /** A frame with no grid to snap to: step the predicted interval plus at most 1 % feedback; an outlier keeps its measured time. */
    private static float predictStep(float stockMultiplier) {
        double dt = stockMultiplier / 60.0;
        if (predicted == 0) predicted = dt;
        double off = dt - predicted;
        double half = 0.5 * predicted;
        boolean far = Math.abs(off) > half;
        predicted += clampSym(off, half) / 16;
        if (far) {
            record(stockMultiplier, stockMultiplier);
            return stockMultiplier;
        }
        double limit = 0.01 * predicted;
        double step = predicted + clampSym(PHASE * carry, limit);
        carry = carry + (dt - step);
        if (Math.abs(carry) > 2 * predicted) {
            step = Math.max(0.5 * predicted, step + carry);
            carry = 0;
        }
        float result = (float) Math.min(5.0, 60.0 * step);
        record(stockMultiplier, result);
        maxCarryMs = Math.max(maxCarryMs, (float) (Math.abs(carry) * 1000.0));
        return result;
    }

    /** Symmetric clamp to [-h, h] as a nested ternary; never throws (Math.clamp throws when h is negative). */
    private static double clampSym(double x, double h) { return x > h ? h : x < -h ? -h : x; }

    /** Grid period in nanoseconds. 0 means no grid (stock). */
    public static long periodNs(boolean vsync, boolean vrrActive, int refreshHz, boolean uncapped, int lockFps) {
        try {
            if (vsync && !vrrActive && refreshHz > 0) return 1_000_000_000L / refreshHz;
            if (!uncapped && lockFps > 0) return 1_000_000_000L / lockFps;
            return 0L;
        } catch (Throwable t) { return 0L; }
    }

    /** With vsync on and no VRR, frames are shown on refresh multiples: a late frame really is shown n periods later. */
    public static boolean quantized(boolean vsync, boolean vrrActive, int refreshHz) { return vsync && !vrrActive && refreshHz > 0; }

    static double meanDt;        // running mean of stock frame seconds (weight 1/16), game thread only
    static long belowCap;        // frames left stock because the game was not holding its cap (minute line)
    static boolean lastQuantized; static long lastPeriodNs;

    /** Snap a stock fpsMultiplier to the grid with vsync quantization (tests and the vsync path). */
    public static float snap(float stockMultiplier, long periodNs) { return snap(stockMultiplier, periodNs, true); }

    /**
     * Snap a stock fpsMultiplier to the grid, updating the carry. Without vsync quantization a frame is shown when it is done, so the
     * grid only describes the frames while the game holds its cap: above 1.03 grid periods (running mean) the stock value is kept.
     */
    public static float snap(float stockMultiplier, long periodNs, boolean quantized) {
        lastQuantized = quantized;
        lastPeriodNs = periodNs;
        if (periodNs > 0 && stockMultiplier < 5.0f) {
            double d = stockMultiplier / 60.0;
            meanDt = meanDt == 0 ? d : meanDt + (d - meanDt) / 16;
            if (!quantized && meanDt > 1.03 * periodNs / 1e9) {
                if (predict) return predictStep(stockMultiplier);
                carry = 0.0;
                belowCap++;
                record(stockMultiplier, stockMultiplier);   // the minute line covers every frame, kept or snapped
                return stockMultiplier;
            }
        }
        if (predict && periodNs <= 0 && stockMultiplier < 5.0f) return predictStep(stockMultiplier);
        if (periodNs <= 0 || stockMultiplier == 5.0f) {
            carry = 0.0;
            stockPrev = stockMultiplier;
            snapPrev = stockMultiplier;
            if (stockMultiplier == 5.0f) maxCarryMs = 0;
            return stockMultiplier;
        }
        double nominal = periodNs / 1_000_000_000.0;
        if (periodNs != nominalNs) { nominalNs = periodNs; period = nominal; carry = 0.0; }
        double dt = stockMultiplier / 60.0;
        long n = Math.max(1, Math.round(dt / period));
        if (Math.abs(dt - n * period) > 0.2 * period) {
            record(stockMultiplier, stockMultiplier);   // between grid points: the measured time, the carry as it is
            return stockMultiplier;
        }
        double limit = 0.01 * period;
        double step = n * period + Math.max(-limit, Math.min(limit, PHASE * carry));
        carry += dt - step;
        if (Math.abs(carry) > 2 * period) {
            long whole = Math.max(Math.round(carry / period), 1 - n);   // at least one period is stepped
            step += whole * period;
            carry -= whole * period;
        } else period = Math.max(0.98 * nominal, Math.min(1.02 * nominal, period + RATE * carry / n));
        float result = (float) (60.0 * step);
        if (result > 5.0f) result = 5.0f;

        record(stockMultiplier, result);
        float c = (float) (Math.abs(carry) * 1000.0);
        if (c > maxCarryMs) maxCarryMs = c;
        return result;
    }

    private static long snapped;
    private static final Window minute = new Window(60_000_000_000L);

    /** Once a minute (game thread): frames snapped, p90 frame-to-frame change of the stock vs the snapped multiplier, largest |carry|. */
    static void minute(long nowNs) {
        snapped++;
        if (minute.due(nowNs) < 0) return;
        int n = ringCount;
        System.out.println(String.format(java.util.Locale.ROOT,
            Log.PREFIX + "frame clock: %d frames snapped, %d left stock below the cap, frame-to-frame change p90 %.1f %% stock vs %.1f %% snapped, max carry %.2f ms (%s grid %.2f ms)",
            snapped - belowCap, belowCap, 100 * p90(stockRel, n), 100 * p90(snapRel, n), maxCarryMs, lastPeriodNs == 0 ? "no" : lastQuantized ? "vsync" : "cap", lastPeriodNs / 1e6));
        snapped = 0;
        belowCap = 0;
        maxCarryMs = 0;
        ringCount = 0;
    }

    private static void record(float stock, float out) {
        stockRel[ringPos] = stockPrev > 0f ? Math.abs((stock - stockPrev) / stockPrev) : 0f;
        snapRel[ringPos] = snapPrev > 0f ? Math.abs((out - snapPrev) / snapPrev) : 0f;
        ringPos = (ringPos + 1) % RING;
        if (ringCount < RING) ringCount++;
        stockPrev = stock;
        snapPrev = out;
    }

    static float[] ringCopy(float[] src, int n) {
        float[] out = new float[n];
        int start = (ringPos - n + RING) % RING;
        for (int i = 0; i < n; i++) out[i] = src[(start + i) % RING];
        return out;
    }

    static float p90(float[] v, int n) {
        if (n == 0) return 0f;
        float[] c = ringCopy(v, n);
        java.util.Arrays.sort(c);
        int idx = (int) Math.ceil(0.9 * (n - 1));
        if (idx >= n) idx = n - 1;
        return c[idx];
    }

    static void resetForTest() {
        carry = 0.0;
        period = 0.0;
        nominalNs = 0;
        ringPos = 0;
        ringCount = 0;
        stockPrev = -1f;
        snapPrev = -1f;
        maxCarryMs = 0;
        minute.reset();
        snapped = 0;
        belowCap = 0;
        meanDt = 0;
        predict = false;
        predicted = 0;
        guard.on = false;
    }
}

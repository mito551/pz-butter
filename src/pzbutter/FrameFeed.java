package pzbutter;

/**
 * Frame feed (B5 leftover): what a frame's time goes to, and the last 1 s window's stats, published for the
 * Viewpoint add-on's Feed reader. One writer (the game thread, through FrameClock), volatile fields, no allocation.
 */
public final class FrameFeed {
    public static final int BALANCED = 0, GPU = 1, MAIN = 2, RCPU = 3;

    public static volatile long windowAtMs, lastHitchMs;   // wall ms; a hitch is an interval over 20 ms
    public static volatile double budgetMs, p50Ms, p90Ms, p99Ms, maxMs, mainMs, gpuMs, renderMs;   // last 1 s window; NaN = unknown
    public static volatile int bound;

    private static long windowStartMs;
    private static double mainSum, gpuSum, renderSum;
    private static int configuredFps = -1;

    private FrameFeed() {}

    /** Every frame, game thread (FrameClock.end telemetry block). */
    static void frame(long intervalNs, long stepNs, long nowMs) {
        if (intervalNs > 20_000_000L) lastHitchMs = nowMs;
        mainSum += stepNs / 1e6;
        if (GpuTimer.lastGpuMs >= 0) gpuSum += GpuTimer.lastGpuMs;
        if (GpuTimer.lastRenderMs >= 0) renderSum += GpuTimer.lastRenderMs;
        if (windowStartMs == 0) windowStartMs = nowMs;
        else if (nowMs - windowStartMs >= 1000) close(nowMs);
    }

    private static void close(long nowMs) {
        if (configuredFps < 0) configuredFps = Settings.num("qualityTargetFps", 60, 30, 144);
        FrameWindow.Stats s = FrameWindow.last(Governor.WINDOW_FRAMES);
        budgetMs = budgetMs(configuredFps, Caps.refreshHz, Quality.capFps());
        p50Ms = s.p50Ms();
        p90Ms = s.p90Ms();
        p99Ms = s.p99Ms();
        maxMs = s.worstMs();
        mainMs = mainSum;
        gpuMs = gpuSum;
        renderMs = renderSum;
        bound = bound(mainMs, gpuMs, renderMs, budgetMs);
        windowAtMs = nowMs;   // last: the reader treats a non-zero atMs as the window being complete
        mainSum = gpuSum = renderSum = 0;
        windowStartMs = nowMs;
    }

    static void resetForTest() {
        windowAtMs = lastHitchMs = windowStartMs = 0;
        budgetMs = p50Ms = p90Ms = p99Ms = maxMs = mainMs = gpuMs = renderMs = Double.NaN;
        bound = 0;
        mainSum = gpuSum = renderSum = 0;
        configuredFps = -1;
    }

    /** Spec G14 Bound. Unknown timings (NaN, and zero GPU) read as 0 and are never the reason for GPU. */
    static int bound(double mainMs, double gpuMs, double renderMs, double budgetMs) {
        double main = Double.isNaN(mainMs) ? 0 : mainMs;
        double gpu = Double.isNaN(gpuMs) ? 0 : gpuMs;
        double rc = Double.isNaN(renderMs) ? 0 : renderMs;
        if (main > 1.45 * budgetMs) {
            if (main >= 42) return MAIN;   // pacing: the main thread is the wall
            if (gpu > 0 && gpu >= 1.15 * rc) return GPU;
            if (rc > 0 && rc >= 1.15 * gpu) return RCPU;
            return BALANCED;
        }
        if (gpu > 0 && gpu >= 1.15 * rc && gpu >= 0.75 * main) return GPU;
        if (main >= 1.15 * gpu && main >= 1.15 * rc) return MAIN;
        if (rc > 0 && rc >= 1.15 * gpu) return RCPU;
        return BALANCED;
    }

    /** The frame budget from the values that are inside 30..360 fps; none left means 60. */
    static double budgetMs(int configuredFps, int refreshHz, int capFps) {
        double min = 0;
        if (configuredFps >= 30 && configuredFps <= 360) min = configuredFps;
        if (refreshHz >= 30 && refreshHz <= 360 && (min == 0 || refreshHz < min)) min = refreshHz;
        if (capFps >= 30 && capFps <= 360 && (min == 0 || capFps < min)) min = capFps;
        return 1000.0 / (min > 0 ? min : 60);
    }
}

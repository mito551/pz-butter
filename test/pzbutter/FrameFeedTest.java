package pzbutter;

/** Tests for {@link FrameFeed}: the bound classification and the 1 s window it publishes (Plan 37, B5 leftover). */
final class FrameFeedTest {
    private FrameFeedTest() {}

    static void run() {
        boundClassification();
        budget();
        window();
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static void near(double a, double b, String what) { check(Math.abs(a - b) < 1e-9, what + ": " + a + " not near " + b); }

    static void boundClassification() {
        check(FrameFeed.bound(10, 15, 8, 16.7) == FrameFeed.GPU, "GPU heavy");
        check(FrameFeed.bound(20, 5, 6, 16.7) == FrameFeed.MAIN, "main 1.15x both");
        check(FrameFeed.bound(30, 10, 5, 16.7) == FrameFeed.GPU, "pacing, under 42 ms: GPU vs render decides");
        check(FrameFeed.bound(45, 10, 5, 16.7) == FrameFeed.MAIN, "pacing at 42 ms or more is MAIN");
        check(FrameFeed.bound(10, 6, 9, 16.7) == FrameFeed.RCPU, "render CPU heavy");
        check(FrameFeed.bound(10, 9, 9, 16.7) == FrameFeed.BALANCED, "balanced");
        check(FrameFeed.bound(10, Double.NaN, 5, 16.7) == FrameFeed.MAIN, "no GPU timing reads as 0 and never as GPU");
        check(FrameFeed.bound(10, 0, 0, 16.7) == FrameFeed.MAIN, "zero GPU and render never read as GPU");
    }

    static void budget() {
        near(FrameFeed.budgetMs(60, 144, 0), 1000 / 60.0, "lowest of target, refresh, cap");
        near(FrameFeed.budgetMs(60, 50, 0), 20, "refresh below target wins");
        near(FrameFeed.budgetMs(144, 0, 0), 1000 / 144.0, "target alone");
        near(FrameFeed.budgetMs(60, 1000, 0), 1000 / 60.0, "values outside 30..360 are ignored");
        near(FrameFeed.budgetMs(20, 0, 0), 1000 / 60.0, "none left means 60");
    }

    static void window() {
        FrameFeed.resetForTest();
        GpuTimer.lastGpuMs = 8;
        GpuTimer.lastRenderMs = 7;
        FrameFeed.frame(1_000_000, 500_000, 10_000);
        check(FrameFeed.windowAtMs == 0, "no window before 1 s");
        FrameFeed.frame(26_000_000, 500_000, 10_500);
        check(FrameFeed.lastHitchMs == 10_500, "a hitch is an interval over 20 ms");
        FrameFeed.frame(1_000_000, 500_000, 11_200);
        check(FrameFeed.windowAtMs == 11_200 && FrameFeed.bound == FrameFeed.BALANCED, "window closed at 11_200");
        near(FrameFeed.mainMs, 1.5, "main sums the step over the window's frames");
        near(FrameFeed.gpuMs, 24, "gpu sums lastGpuMs over the window's frames");
        near(FrameFeed.renderMs, 21, "render sums lastRenderMs over the window's frames");
        FrameFeed.resetForTest();
    }
}

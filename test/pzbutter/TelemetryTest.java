package pzbutter;

import java.util.Locale;

/** Plan 24b: telemetry core. */
final class TelemetryTest {
    private TelemetryTest() {}

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static final long MS = 1_000_000L;

    static void run() throws Exception {
        windowPercentiles();
        windowSlides();
        windowDiscards();
        windowWraps();
        windowIdle();
    }

    static void windowPercentiles() {
        FrameWindow.resetForTest();
        for (int i = 1; i <= 100; i++) FrameWindow.add(i * MS);
        FrameWindow.Stats s = FrameWindow.last(100);
        check(s.frames() == 100 && s.p50Ms() == 50 && s.p95Ms() == 95 && s.p99Ms() == 99 && s.worstMs() == 100 && s.low1Ms() == 100, "percentiles " + s);
    }

    static void windowSlides() {
        FrameWindow.resetForTest();
        for (int i = 0; i < 600; i++) FrameWindow.add(10 * MS);
        for (int i = 0; i < 300; i++) FrameWindow.add(20 * MS);
        check(FrameWindow.last(300).p50Ms() == 20 && FrameWindow.last(900).p50Ms() == 10, "slides");
    }

    static void windowDiscards() {
        FrameWindow.resetForTest();
        FrameWindow.add(0); FrameWindow.add(-5); FrameWindow.add(6_000_000_000L);
        check(FrameWindow.count() == 0, "discards");
    }

    static void windowWraps() {
        FrameWindow.resetForTest();
        for (int i = 1; i <= 20_000; i++) FrameWindow.add((long) i * 1000);   // 1 us .. 20 ms
        FrameWindow.Stats s = FrameWindow.last(8192);
        check(s.frames() == 8192 && s.worstMs() == 20.0, "wraps " + s);
        check(s.avgMs() > 15.0, "newest values " + s.avgMs());
    }

    static void windowIdle() {
        FrameWindow.resetForTest();
        FrameWindow.Stats s = FrameWindow.last(300);
        check(s.frames() == 0 && Double.isNaN(s.p50Ms()), "idle");
    }
}

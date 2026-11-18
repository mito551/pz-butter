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
        allocDelta();
        gcKinds();
        gcDrainClears();
        gcListenerLive();
    }

    static void allocDelta() {
        AllocGc.resetForTest();
        AllocGc.watch(AllocGc.MAIN, Thread.currentThread());
        AllocGc.frameEnd();
        long[] keep = new long[500_000];   // 4 MB
        AllocGc.frameEnd();
        check(keep.length == 500_000 && AllocGc.drainMinute().allocBytes()[AllocGc.MAIN] >= 4_000_000, "allocDelta");
    }

    static void gcKinds() {
        AllocGc.resetForTest();
        AllocGc.onGc(new AllocGc.GcEvent("ZGC Pauses", "end of GC pause", "x", 0, 3));
        AllocGc.onGc(new AllocGc.GcEvent("ZGC Cycles", "end of GC cycle", "x", 0, 120));
        AllocGc.onGc(new AllocGc.GcEvent("G1 Young Generation", "end of minor GC", "x", 0, 8));
        AllocGc.Minute m = AllocGc.drainMinute();
        check(m.pauses() == 2 && m.pauseMs() == 11 && m.concurrent() == 1 && m.concurrentMs() == 120 && m.worstPauseMs() == 8, "gcKinds " + m);
    }

    static void gcDrainClears() {
        AllocGc.Minute m = AllocGc.drainMinute();
        check(m.pauses() == 0 && m.pauseMs() == 0 && m.concurrent() == 0 && m.worstPauseMs() == 0 && m.allocBytes()[0] == 0, "gcDrainClears");
    }

    static void gcListenerLive() throws Exception {
        AllocGc.resetForTest();
        AllocGc.init();
        if (!AllocGc.gcAvailable) { System.out.println("[test] gcListenerLive: no GC notifications on this JVM, skipped"); return; }
        System.gc();
        Thread.sleep(200);
        check(!AllocGc.eventsBetween(0, Long.MAX_VALUE).isEmpty(), "gcListenerLive");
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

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
        classRules();
        classWithoutGpu();
        threadCpuTop();
        threadCpuNames();
        threadCpuIdle();
        threadCpuPrunes();
        hostParse();
        hostGarbage();
        hostWindows();
        gapCounts();
        gapLine();
        gcPauseStreamStarts();
    }

    /** Threads 1..n with the given CPU percentages over a 1 s wall interval. */
    static String top(double[] pct, String[] names, java.util.Map<Long, Long> prev) {
        long[] ids = new long[pct.length], now = new long[pct.length];
        for (int i = 0; i < pct.length; i++) { ids[i] = i + 1; now[i] = (long) (pct[i] / 100.0 * 1_000_000_000L); prev.putIfAbsent(ids[i], 0L); }
        return ThreadCpu.top(ids, names, now, prev, 1_000_000_000L);
    }

    static void threadCpuTop() {
        String t = top(new double[] {90, 40, 10, 2, 0.2}, new String[] {"A", "B", "C", "D", "E"}, new java.util.HashMap<>());
        check(t.equals("A=90% | B=40% | C=10% | D=2%"), t);
    }

    static void threadCpuNames() {
        check(top(new double[] {50}, new String[] {"Lighting Thread"}, new java.util.HashMap<>()).equals("Lighting=50%"), "Thread suffix");
        check(top(new double[] {50}, new String[] {"abcdefghijklmnopqrst"}, new java.util.HashMap<>()).equals("abcdefghijklmn=50%"), "cut to 14");
    }

    static void threadCpuIdle() {
        check(top(new double[] {0.1, 0.2}, new String[] {"A", "B"}, new java.util.HashMap<>()).equals("threads=all idle"), "idle");
    }

    static void threadCpuPrunes() {
        java.util.Map<Long, Long> prev = new java.util.HashMap<>();
        prev.put(99L, 5L);
        top(new double[] {10}, new String[] {"A"}, prev);
        check(!prev.containsKey(99L) && prev.containsKey(1L), "prunes");
    }

    static void hostParse() {
        check(HostMem.parseStatus("Name:\tjava\nVmRSS:\t 1234567 kB\nVmSwap:\t 42 kB\n", "VmRSS") == 1234567, "rss");
        check(HostMem.parseStatus("VmRSS:\t 1 kB\nVmSwap:\t 42 kB\n", "VmSwap") == 42, "swap");
        check(HostMem.parseMeminfo("MemTotal: 100 kB\nMemAvailable:   8765 kB\n") == 8765, "avail");
        check(HostMem.parsePsi("some avg10=0.12 avg60=0.05 avg300=0.01 total=1\nfull avg10=0.00 avg60=0 avg300=0 total=0\n") == 120, "psi");
    }

    static void hostGarbage() {
        check(HostMem.parseStatus("", "VmRSS") == -1 && HostMem.parseStatus("Name: x\n", "VmRSS") == -1 && HostMem.parseStatus("VmRSS: x kB\n", "VmRSS") == -1, "status garbage");
        check(HostMem.parseMeminfo("") == -1 && HostMem.parseMeminfo("MemAvailable: x kB") == -1, "meminfo garbage");
        check(HostMem.parsePsi("") == -1 && HostMem.parsePsi("some avg10=x") == -1, "psi garbage");
    }

    static void hostWindows() {
        String w = HostMem.warn(new HostMem.Sample(-1, -1, -1, -1, 1200), false);
        check(w != null && w.startsWith("low OS commit: 1200 MiB"), "low " + w);
        check(HostMem.warn(new HostMem.Sample(-1, -1, -1, -1, 2000), true) == null, "hysteresis");
        String r = HostMem.warn(new HostMem.Sample(-1, -1, -1, -1, 2600), true);
        check(r != null && r.startsWith("OS commit recovered"), "recovered " + r);
    }

    static void gapCounts() {
        FrameGap.readAndReset();
        FrameGap.add(16 * MS, 1000); FrameGap.add(120 * MS, 2000); FrameGap.add(700 * MS, 10_000); FrameGap.add(16 * MS, 11_000);
        FrameGap.Read r = FrameGap.readAndReset();
        check(r.frames() == 4 && r.over100() == 2 && r.maxMs() == 700 && r.gapMs() == 700 && r.gapEndEpochMs() == 10_000, "gap " + r);
        FrameGap.Read z = FrameGap.readAndReset();
        check(z.frames() == 0 && z.over100() == 0 && z.maxMs() == 0 && z.gapEndEpochMs() == 0, "second read");
    }

    static void gapLine() {
        check(FrameGap.line(new FrameGap.Read(4, 2, 700, 10_000, 700)).equals("frame gap start_ms=9300 duration_ms=700"), "line");
        check(FrameGap.line(new FrameGap.Read(4, 2, 120, 0, 0)) == null, "no gap");
    }

    static void gcPauseStreamStarts() {
        Settings.load(SelfTest.write("enabled=true\ngcPauseStream=true\n"));
        boolean started = GcPauses.start();
        System.gc();
        GcPauses.stop();
        Settings.load(SelfTest.write("enabled=true\n"));
        check(started, "stream starts on the test JVM");
    }

    static void classRules() {
        double nan = Double.NaN;
        check(FrameClass.of(16.7, 15.5, 3, 4, nan, 90, 70).equals("main"), "main");
        check(FrameClass.of(16.7, 5, 15.2, 4, nan, 90, 70).equals("render"), "render");
        check(FrameClass.of(16.7, 5, 6, 15.5, nan, 90, 70).equals("gpu"), "gpu");
        check(FrameClass.of(16.7, 5, 12, 15.5, nan, 90, 70).equals("mixed"), "mixed");
        check(FrameClass.of(16.7, 5, 4, 6, 16.67, 90, 70).equals("limited"), "limited");
        check(FrameClass.of(16.7, 5, 4, 6, nan, 90, 70).equals("mixed"), "limited needs a cap");
    }

    static void classWithoutGpu() {
        check(FrameClass.of(16.7, 5, 4, Double.NaN, 16.67, 90, 70).equals("limited"), "limited without gpu");
        check(FrameClass.ratios(16.7, 5, 4, Double.NaN, 16.67, 90, 70).endsWith("gpu n/a"), FrameClass.ratios(16.7, 5, 4, Double.NaN, 16.67, 90, 70));
        check(FrameClass.ratios(16.7, 8.35, 4.175, 0, 16.67, 90, 70).startsWith("main 0.50 submit 0.25 gpu 0.00"), "two decimals");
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

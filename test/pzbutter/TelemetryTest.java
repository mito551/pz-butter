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
        gcLookupKeepsMinute();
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
        levelParse();
        minuteLine();
        minuteNoFrames();
        csvRowMatchesHeader();
        csvRotatesWithHeader();
        jfrEventsRecorded();
        mainIsCpuNotWall();
        gcPauseStreamAloneStarts();
        forcedOffGuardsStayOff();
        submitIsWallBetweenPostRenderAndSwap();
        eventsOffWithoutRecording();
        frameCountNotCapped();
    }

    static void mainIsCpuNotWall() {
        double c = FrameClock.cpuMs, s = FrameClock.stepMs;
        FrameClock.cpuMs = 3; FrameClock.stepMs = 16;
        try { check(Telemetry.mainSample() == 3, "main sample is the thread's CPU, not the step's wall time"); }
        finally { FrameClock.cpuMs = c; FrameClock.stepMs = s; }
    }

    static void gcPauseStreamAloneStarts() {
        SelfTest.load("enabled=true\ngcPauseStream=true\n");
        Telemetry.init();   // telemetryLevel off
        boolean on = GcPauses.running();
        GcPauses.stop();
        SelfTest.load("enabled=true\n");
        check(on, "gcPauseStream=true starts the stream with telemetryLevel off");
    }

    static void forcedOffGuardsStayOff() {
        SelfTest.load("enabled=true\ntelemetryLevel=full\n");
        Settings.force(java.util.List.of("glCounters", "bakeBudgetGpu"));
        boolean gl = GlCounts.guard.on, gt = GpuTimer.guard.on;
        GlCounts.guard.on = false; GpuTimer.guard.on = false;
        Telemetry.init();
        boolean glAfter = GlCounts.guard.on, gtAfter = GpuTimer.guard.on;
        Telemetry.stop();
        GcPauses.stop();
        GlCounts.guard.on = gl; GpuTimer.guard.on = gt; GpuTimer.segmentsOn = false;
        SelfTest.load("enabled=true\n");
        check(!glAfter && !gtAfter, "telemetry must not switch on a guard modCompat forced off: " + glAfter + " " + gtAfter);
    }

    static void submitIsWallBetweenPostRenderAndSwap() {
        Telemetry.takeSubmitMs();
        Telemetry.noteSubmit(1_000L, 1_000L + 4 * MS);
        Telemetry.noteSubmit(10_000L, 10_000L + 6 * MS);
        check(Telemetry.takeSubmitMs() == 5.0, "mean of the two frames");
        check(Double.isNaN(Telemetry.takeSubmitMs()), "nothing new is NaN");
    }

    static void eventsOffWithoutRecording() throws Exception {
        check(!TelemetryEvents.enabled(), "no recording, no events");
        try (jdk.jfr.Recording r = new jdk.jfr.Recording()) {
            r.enable("jdk.GCPhasePause");
            r.start();
            check(!TelemetryEvents.enabled(), "another event type does not enable ours");
            r.stop();
        }
    }

    static void frameCountNotCapped() {
        FrameWindow.Stats s = new FrameWindow.Stats(8192, 7, 7, 7, 7, 7, 7, 7);
        check(Telemetry.withCount(s, 8640).frames() == 8640 && Telemetry.withCount(s, 8640).p50Ms() == 7, "count from the gap counter");
    }

    static void jfrEventsRecorded() throws Exception {
        java.nio.file.Path dump = java.nio.file.Files.createTempFile("pzbjfr", ".jfr");
        try (jdk.jfr.Recording r = new jdk.jfr.Recording()) {
            r.enable("pzbutter.Frame");
            r.enable("pzbutter.GpuSegments");
            r.enable("pzbutter.GlCounters");
            r.start();
            TelemetryEvents.frame(1, 16.5, 5.5, new double[] {1, 2, 3}, 6, new long[] {10, 20, 3, 4, 5000});
            TelemetryEvents.frame(2, 17.5, 6.5, new double[] {1, 2, 3}, 6, new long[] {10, 20, 3, 4, 5000});
            r.stop();
            r.dump(dump);
        }
        java.util.List<jdk.jfr.consumer.RecordedEvent> ev = jdk.jfr.consumer.RecordingFile.readAllEvents(dump);
        long frames = ev.stream().filter(e -> e.getEventType().getName().equals("pzbutter.Frame")).count();
        check(frames == 2, "two frame events " + frames);
        check(ev.stream().anyMatch(e -> e.getEventType().getName().equals("pzbutter.Frame") && e.getDouble("intervalMs") == 17.5 && e.getLong("frameNo") == 2), "interval value");
    }

    static Telemetry.Minute minute(FrameWindow.Stats f, double gpu) {
        return new Telemetry.Minute(1000, f, new FrameGap.Read(f.frames(), 2, 120, 0, 0), 5.2, 4.1, gpu, gpu, 1234.5, 2.0,
            new AllocGc.Minute(new long[] {60_000_000L, 30_000_000L, 0}, 3, 21, 1, 150, 12), 60.0, new HostMem.Sample(2_000_000, -1, 5_000_000, 120, -1),
            1500, 4096, "limited", "main 0.31 submit 0.25 gpu n/a", null);
    }

    static void levelParse() {
        check(Telemetry.parseLevel("off") == 0 && Telemetry.parseLevel("light") == 1 && Telemetry.parseLevel("full") == 2 && Telemetry.parseLevel("deep") == 3
            && Telemetry.parseLevel("LIGHT") == 1 && Telemetry.parseLevel("x") == 0, "levelParse");
    }

    static void minuteLine() {
        String l = Telemetry.line(minute(new FrameWindow.Stats(3600, 16.7, 16.6, 17.5, 20.1, 40, 25.0, 18), Double.NaN));
        String want = "telemetry: 3600 frames p50 16.6 p95 17.5 p99 20.1 1%low 25.0 ms | main 5.2 submit 4.1 gpu n/a/n/a ms | 1234.5 draws/frame uploads 2.0 MB/s"
            + " | alloc main 1.0 render 0.5 light 0.0 MB/s | gc 3 pauses 21 ms (worst 12), 1 concurrent | limited (main 0.31 submit 0.25 gpu n/a)";
        check(l.equals(want), l);
    }

    static void minuteNoFrames() {
        double nan = Double.NaN;
        String l = Telemetry.line(minute(new FrameWindow.Stats(0, nan, nan, nan, nan, nan, nan, nan), nan));
        check(l.startsWith("telemetry: 0 frames") && !l.contains("NaN"), l);
    }

    static void csvRowMatchesHeader() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            String row = Telemetry.csvRow(minute(new FrameWindow.Stats(3600, 16.7, 16.6, 17.5, 20.1, 40, 25.0, 18), Double.NaN));
            String[] f = row.split(",", -1), h = Telemetry.CSV_HEADER.split(",", -1);
            check(f.length == h.length, f.length + " vs " + h.length + " " + row);
            check(f[java.util.Arrays.asList(h).indexOf("p50_ms")].equals("16.600"), "dot " + row);
            check(f[java.util.Arrays.asList(h).indexOf("swap_kb")].isEmpty() && f[java.util.Arrays.asList(h).indexOf("commit_left_mb")].isEmpty(), "-1 is empty");
            check(f[java.util.Arrays.asList(h).indexOf("gpu_p50_ms")].isEmpty(), "NaN is empty");
        } finally { Locale.setDefault(old); }
    }

    static void csvRotatesWithHeader() throws Exception {
        java.io.File f = new java.io.File(java.nio.file.Files.createTempDirectory("pzbtel").toFile(), "telemetry.csv");
        String row = Telemetry.csvRow(minute(new FrameWindow.Stats(3600, 16.7, 16.6, 17.5, 20.1, 40, 25.0, 18), 5.0));
        for (int i = 0; i < 12_000 && !new java.io.File(f.getPath() + ".1").exists(); i++) Telemetry.writeCsv(f, row);
        check(new java.io.File(f.getPath() + ".1").exists(), "rotated");
        check(java.nio.file.Files.readAllLines(f.toPath()).get(0).equals(Telemetry.CSV_HEADER), "new file starts with the header");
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
        check(w != null && w.startsWith("low OS commit: 1200 MiB") && w.contains("pagefile"), "low " + w);
        String linux = HostMem.warn(new HostMem.Sample(900_000, 0, 1_000_000, 0, 1200), false);
        check(linux != null && linux.startsWith("low OS commit: 1200 MiB") && !linux.contains("pagefile") && !linux.contains("Windows"), "no Windows advice on Linux: " + linux);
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
        SelfTest.load("enabled=true\ngcPauseStream=true\n");
        boolean started = GcPauses.start();
        System.gc();
        GcPauses.stop();
        SelfTest.load("enabled=true\n");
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
        check(FrameClass.ratios(16.7, 5, 4, Double.NaN).endsWith("gpu n/a"), FrameClass.ratios(16.7, 5, 4, Double.NaN));
        check(FrameClass.ratios(16.7, 8.35, 4.175, 0).startsWith("main 0.50 submit 0.25 gpu 0.00"), "two decimals");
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
        AllocGc.deafForTest = true;
        try {
            AllocGc.resetForTest();
            AllocGc.onGc(new AllocGc.GcEvent("ZGC Pauses", "end of GC pause", "x", 0, 3));
            AllocGc.onGc(new AllocGc.GcEvent("ZGC Cycles", "end of GC cycle", "x", 0, 120));
            AllocGc.onGc(new AllocGc.GcEvent("G1 Young Generation", "end of minor GC", "x", 0, 8));
            AllocGc.Minute m = AllocGc.drainMinute();
            check(m.pauses() == 2 && m.pauseMs() == 11 && m.concurrent() == 1 && m.concurrentMs() == 120 && m.worstPauseMs() == 8, "gcKinds " + m);
        } finally { AllocGc.deafForTest = false; }
    }

    /** The spike lookup drains the queue every frame; the minute must still count what it took, and a pause begun before the window overlaps it. */
    static void gcLookupKeepsMinute() {
        AllocGc.deafForTest = true;
        try {
            AllocGc.resetForTest();
            AllocGc.onGc(new AllocGc.GcEvent("G1 Young Generation", "end of minor GC", "x", 1_000, 30));
            check(AllocGc.eventsBetween(1_010, 1_050).size() == 1, "a pause begun before the window overlaps it");
            AllocGc.Minute m = AllocGc.drainMinute();
            check(m.pauses() == 1 && m.pauseMs() == 30, "gcLookupKeepsMinute " + m);
        } finally { AllocGc.deafForTest = false; }
    }

    static void gcDrainClears() {
        // an earlier test's live GC listener can queue a real collection between two drains: retry the pair, with a pause so a
        // burst of notifications can end (three back-to-back tries were not enough on a loaded machine, 2026-11-30)
        AllocGc.Minute m = AllocGc.drainMinute();
        for (int i = 0; i < 50 && (m.pauses() > 0 || m.concurrent() > 0); i++) {
            java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            AllocGc.drainMinute(); m = AllocGc.drainMinute();
        }
        check(m.pauses() == 0 && m.pauseMs() == 0 && m.concurrent() == 0 && m.worstPauseMs() == 0 && m.allocBytes()[0] == 0, "gcDrainClears " + m);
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

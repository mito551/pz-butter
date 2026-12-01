package pzbutter;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/**
 * The per-minute telemetry record (OWN 2): one console line, a row of telemetry.csv, and a run header. Levels: off, light (clocks, GC,
 * allocation, GL counters, host memory, frame gaps), full (adds GPU segments, per-thread CPU, the GC pause stream), deep (what 24c and 24e
 * register). Everything that walks threads, reads /proc or sorts runs on one daemon worker; only FrameWindow.add, AllocGc.frameEnd and
 * FrameGap.add run in the frame.
 */
final class Telemetry {
    private Telemetry() {}

    static final Guard guard = new Guard("telemetryLevel");
    static volatile int level;

    static final String CSV_HEADER = "epoch_ms,frames,over100,max_ms,p50_ms,p95_ms,p99_ms,low1_ms,main_ms,submit_ms,gpu_p50_ms,gpu_p95_ms,draws,upload_mb_s,"
        + "alloc_main_mb_s,alloc_render_mb_s,alloc_light_mb_s,gc_pauses,gc_pause_ms,gc_concurrent_ms,heap_used_mb,heap_max_mb,rss_kb,swap_kb,avail_kb,"
        + "psi_some10,commit_left_mb,class";

    static final long CSV_LIMIT = 1L << 20;
    static final long TICK_MS = 2_000L, MINUTE_MS = 60_000L;

    record Minute(long epochMs, FrameWindow.Stats frames, FrameGap.Read gaps, double mainMs, double submitMs, double gpuP50Ms, double gpuP95Ms,
                  double drawsPerFrame, double uploadMbPerS, AllocGc.Minute gc, double seconds, HostMem.Sample host, long heapUsedMb, long heapMaxMb,
                  String cls, String ratios, String threads) {}

    static int parseLevel(String v) {
        if (v == null) return 0;
        return switch (v.trim().toLowerCase(Locale.ROOT)) { case "light" -> 1; case "full" -> 2; case "deep" -> 3; default -> 0; };
    }

    // ---- formatting (pure) ----

    private static String n(double v) { return Double.isNaN(v) ? "n/a" : Fmt.f1(v); }

    private static String mbps(long bytes, double seconds) { return seconds <= 0 ? "n/a" : Fmt.f1(bytes / 1e6 / seconds); }

    /** The minute line without its prefix, plus a second line with the thread list at level full. */
    static String line(Minute m) {
        FrameWindow.Stats f = m.frames();
        StringBuilder b = new StringBuilder("telemetry: ").append(f.frames()).append(" frames");
        if (f.frames() > 0) b.append(" p50 ").append(n(f.p50Ms())).append(" p95 ").append(n(f.p95Ms())).append(" p99 ").append(n(f.p99Ms()))
            .append(" 1%low ").append(n(f.low1Ms())).append(" ms");
        long[] a = m.gc().allocBytes();
        b.append(" | main ").append(n(m.mainMs())).append(" submit ").append(n(m.submitMs())).append(" gpu ").append(n(m.gpuP50Ms())).append('/').append(n(m.gpuP95Ms())).append(" ms")
            .append(" | ").append(n(m.drawsPerFrame())).append(" draws/frame uploads ").append(n(m.uploadMbPerS())).append(" MB/s")
            .append(" | alloc main ").append(mbps(a[AllocGc.MAIN], m.seconds())).append(" render ").append(mbps(a[AllocGc.RENDER], m.seconds()))
            .append(" light ").append(mbps(a[AllocGc.LIGHTING], m.seconds())).append(" MB/s")
            .append(" | gc ").append(m.gc().pauses()).append(" pauses ").append(m.gc().pauseMs()).append(" ms (worst ").append(m.gc().worstPauseMs()).append("), ")
            .append(m.gc().concurrent()).append(" concurrent")
            .append(" | ").append(m.cls()).append(" (").append(m.ratios()).append(')');
        if (m.threads() != null && !m.threads().isEmpty()) b.append("\ntelemetry: ").append(m.threads());
        return b.toString();
    }

    private static String c(double v) { return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.3f", v); }

    private static String c(long v) { return v < 0 ? "" : Long.toString(v); }

    static String csvRow(Minute m) {
        FrameWindow.Stats f = m.frames();
        long[] a = m.gc().allocBytes();
        double s = m.seconds();
        HostMem.Sample h = m.host();
        return String.join(",", Long.toString(m.epochMs()), Long.toString(f.frames()), Long.toString(m.gaps().over100()), c(m.gaps().maxMs()),
            c(f.p50Ms()), c(f.p95Ms()), c(f.p99Ms()), c(f.low1Ms()), c(m.mainMs()), c(m.submitMs()), c(m.gpuP50Ms()), c(m.gpuP95Ms()),
            c(m.drawsPerFrame()), c(m.uploadMbPerS()),
            c(s > 0 ? a[AllocGc.MAIN] / 1e6 / s : Double.NaN), c(s > 0 ? a[AllocGc.RENDER] / 1e6 / s : Double.NaN), c(s > 0 ? a[AllocGc.LIGHTING] / 1e6 / s : Double.NaN),
            Integer.toString(m.gc().pauses()), Long.toString(m.gc().pauseMs()), Long.toString(m.gc().concurrentMs()),
            Long.toString(m.heapUsedMb()), Long.toString(m.heapMaxMb()), c(h.rssKb()), c(h.swapKb()), c(h.availKb()),
            h.psiSome10Milli() < 0 ? "" : String.format(Locale.ROOT, "%.3f", h.psiSome10Milli() / 1000.0), c(h.commitLeftMb()), m.cls());
    }

    /** Appends one row; the file rotates to .1 past CSV_LIMIT and every new file starts with the header. */
    static void writeCsv(File f, String row) throws java.io.IOException {
        if (!f.exists() || f.length() == 0) LogSink.append(f, CSV_HEADER);
        else if (f.length() >= CSV_LIMIT) {
            File old = new File(f.getPath() + ".1");
            old.delete();
            f.renameTo(old);
            LogSink.append(f, CSV_HEADER);
        }
        LogSink.append(f, row);
    }

    // ---- run header ----

    private static volatile String glInfo = "n/a";
    private static volatile boolean glRead;

    /** Render thread, every swap while telemetry is on: reads the GL strings once. */
    static void onSwap() {
        if (glRead) return;
        glRead = true;
        try {
            glInfo = org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER) + " / " + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION);
        } catch (Throwable t) { glInfo = "n/a"; }
    }

    static String header() {
        StringBuilder gcs = new StringBuilder();
        try {
            for (var g : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) gcs.append(gcs.length() == 0 ? "" : "+").append(g.getName());
        } catch (Throwable t) { gcs.append("n/a"); }
        String res = "n/a";
        try { res = zombie.core.Core.getInstance().getScreenWidth() + "x" + zombie.core.Core.getInstance().getScreenHeight(); } catch (Throwable ignored) { }
        String rev;
        try { rev = Preload.gameRevision(); } catch (Throwable t) { rev = "n/a"; }
        return "run: revision " + rev + ", java " + System.getProperty("java.version") + ", gc " + gcs + ", heap max " + (Runtime.getRuntime().maxMemory() >> 20) + " MB, os "
            + System.getProperty("os.name") + " " + System.getProperty("os.version") + ", gpu " + glInfo + ", " + res;
    }

    // ---- the worker ----

    /** True when jdk.jfr is present and telemetry is on; the frame step then asks TelemetryEvents whether a recording wants the events. */
    static volatile boolean jfr;

    /** Main thread, once per frame, only when {@link #jfr}. The JFR classes load on the first call. */
    static void jfrFrame(long frameNo, double intervalMs, double mainMs) {
        if (!TelemetryEvents.enabled()) return;
        long[] d = GlCounts.last();
        long tex = 0;
        for (int i = GlCounts.TEX_BIND_0; i <= GlCounts.TEX_BIND_HIGH; i++) tex += d[i];
        TelemetryEvents.frame(frameNo, intervalMs, mainMs, GpuTimer.lastSegmentsMs(), GpuTimer.lastSpanMs(),
            new long[] {d[GlCounts.DRAW_ARRAYS] + d[GlCounts.DRAW_ELEMENTS] + d[GlCounts.DRAW_OTHER], d[GlCounts.VERTICES], d[GlCounts.PROGRAM], tex,
                d[GlCounts.BUFDATA_BYTES] + d[GlCounts.SUBDATA_BYTES]});
    }

    private static Thread worker;
    private static final double[] steps = new double[40], renders = new double[40], gpus = new double[40];
    private static int nSteps, nRenders, nGpus;
    private static long prevFrames;
    private static long[] prevGl = new long[GlCounts.N];
    private static HostMem.Sample host = new HostMem.Sample(-1, -1, -1, -1, -1);
    private static boolean commitLow;
    private static String threads = "";
    private static long minuteStartNs;

    static void init() {
        level = Settings.enabled ? parseLevel(Settings.text("telemetryLevel", "off")) : 0;
        guard.on = level > 0;
        GcPauses.start();   // the key alone is enough; level full also asks for it
        if (level == 0 && !Settings.flag("stallCapture")) return;
        if (level > 0) {
            if (!Settings.forced("glCounters")) GlCounts.guard.on = true;   // light and above need the GL counters, unless modCompat yielded them
            AllocGc.init();
            try { Class.forName("jdk.jfr.Event"); jfr = true; } catch (Throwable t) { jfr = false; }
        }
        if (level >= 2 && !Settings.forced("bakeBudgetGpu")) {
            GpuTimer.segmentsOn = true;
            GpuTimer.guard.on = true;
        }
        if (level > 0) Log.say("telemetry level " + (level == 1 ? "light" : level == 2 ? "full" : "deep"));
        worker = new Thread(Telemetry::loop, "PZ Butter telemetry");
        worker.setDaemon(true);
        worker.start();
    }

    /** Test seam and shutdown: ends the worker. */
    static void stop() {
        Thread w = worker;
        worker = null;
        if (w != null) w.interrupt();
        guard.on = false;
        level = 0;
        jfr = false;
    }

    /** The main thread's CPU time for the frame: its wall time also counts the wait for the render thread (pushFrameDown), which would make every minute look main-bound. */
    static double mainSample() { return FrameClock.cpuMs; }

    // Render thread: wall time from postRender entry to swap entry, summed; the worker takes the mean since its last take.
    private static long submitStartNs;
    private static volatile long submitSumNs, submitN;
    private static long takenSumNs, takenN;

    static void postRender() { submitStartNs = System.nanoTime(); }

    static void swapBegin() { if (submitStartNs != 0) { noteSubmit(submitStartNs, System.nanoTime()); submitStartNs = 0; } }

    static void noteSubmit(long startNs, long endNs) {
        if (endNs < startNs) return;
        submitSumNs += endNs - startNs;   // single writer: the render thread
        submitN++;
    }

    /** Worker: mean submit ms since the last call, NaN when no frame was submitted. */
    static synchronized double takeSubmitMs() {
        long s = submitSumNs, n = submitN;
        long ds = s - takenSumNs, dn = n - takenN;
        takenSumNs = s; takenN = n;
        return dn <= 0 ? Double.NaN : ds / 1e6 / dn;
    }

    /** The minute's frame statistics with the frame count from the gap counter (the ring caps at 8192). */
    static FrameWindow.Stats withCount(FrameWindow.Stats s, long frames) {
        return new FrameWindow.Stats((int) Math.min(Integer.MAX_VALUE, frames), s.avgMs(), s.p50Ms(), s.p95Ms(), s.p99Ms(), s.worstMs(), s.low1Ms(), s.p90Ms());
    }

    private static void loop() {
        try {
            long next = System.currentTimeMillis() + MINUTE_MS;
            minuteStartNs = System.nanoTime();
            while (true) {
                Thread.sleep(TICK_MS);
                tick();
                if (System.currentTimeMillis() >= next) {
                    next += MINUTE_MS;
                    emit();
                }
            }
        } catch (InterruptedException e) {
            // stopped
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void add(double[] a, int n, double v) { if (n < a.length) a[n] = v; }

    private static void tick() {
        try {
            if (level == 0) {   // the worker runs for stallCapture alone: no minute will reset the gap, so take it here
                FrameGap.Read g = FrameGap.readAndReset();
                if (g.gapEndEpochMs() != 0) StallCapture.offer(g.gapEndEpochMs(), g.gapMs());
                return;
            }
            if (!guard.on) return;   // tripped: stop sampling (the worker lives on only for stallCapture's gap, above)
            host = HostMem.sample();
            String w = HostMem.warn(host, commitLow);
            if (w != null) { commitLow = !commitLow; Log.say(w); }
            long frames = FrameWindow.count();
            long df = frames - prevFrames;
            prevFrames = frames;
            if (nSteps < steps.length && df > 0 && mainSample() > 0) steps[nSteps++] = mainSample();
            double sub = takeSubmitMs();
            if (!Double.isNaN(sub) && nRenders < renders.length) renders[nRenders++] = sub;
            if (GpuTimer.guard.on && GpuTimer.lastGpuMs >= 0 && nGpus < gpus.length) gpus[nGpus++] = GpuTimer.lastGpuMs;
            if (level >= 2) threads = ThreadCpu.sample();
            FrameGap.Read g = FrameGap.peek();
            if (g.gapEndEpochMs() != 0) StallCapture.offer(g.gapEndEpochMs(), g.gapMs());
        } catch (Throwable t) { guard.fail(t); }
    }

    static double median(double[] a, int n) { return quantile(a, n, 0.5); }

    static double quantile(double[] a, int n, double q) {
        if (n <= 0) return Double.NaN;
        double[] c = Arrays.copyOf(a, n);
        Arrays.sort(c);
        return c[Math.max(0, Math.min(n - 1, (int) Math.ceil(q * n) - 1))];
    }

    private static double capMs() {
        try {
            int fps = zombie.core.PerformanceSettings.getLockFPS();
            return fps <= 0 || fps > 1000 ? Double.NaN : 1000.0 / fps;
        } catch (Throwable t) { return Double.NaN; }
    }

    private static void emit() {
        if (level == 0) return;
        try {
            long now = System.nanoTime();
            double seconds = (now - minuteStartNs) / 1e9;
            minuteStartNs = now;
            FrameGap.Read gaps = FrameGap.readAndReset();
            FrameWindow.Stats fs = FrameWindow.last((int) Math.min(gaps.frames(), FrameWindow.RING));
            if (fs.frames() > 0) fs = withCount(fs, gaps.frames());
            long[] gl = GlCounts.total();
            double frames = Math.max(1, gaps.frames());
            long draws = gl[GlCounts.DRAW_ARRAYS] + gl[GlCounts.DRAW_ELEMENTS] + gl[GlCounts.DRAW_OTHER]
                - prevGl[GlCounts.DRAW_ARRAYS] - prevGl[GlCounts.DRAW_ELEMENTS] - prevGl[GlCounts.DRAW_OTHER];
            long up = gl[GlCounts.BUFDATA_BYTES] + gl[GlCounts.SUBDATA_BYTES] - prevGl[GlCounts.BUFDATA_BYTES] - prevGl[GlCounts.SUBDATA_BYTES];
            prevGl = gl;
            double main = median(steps, nSteps), submit = median(renders, nRenders);
            double gp50 = quantile(gpus, nGpus, 0.5), gp95 = quantile(gpus, nGpus, 0.95);
            nSteps = nRenders = nGpus = 0;
            int bound = Settings.num("telemetryBoundPct", 90, 50, 100), free = Settings.num("telemetryFreePct", 70, 10, 100);
            double cap = capMs();
            String cls = fs.frames() == 0 ? "idle" : FrameClass.of(fs.p50Ms(), main, submit, gp50, cap, bound, free);
            String ratios = fs.frames() == 0 ? "n/a" : FrameClass.ratios(fs.p50Ms(), main, submit, gp50);
            Runtime rt = Runtime.getRuntime();
            Minute m = new Minute(System.currentTimeMillis(), fs, gaps, main, submit, gp50, gp95, draws / frames, up / 1e6 / Math.max(1e-9, seconds),
                AllocGc.drainMinute(), seconds, host, (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20, cls, ratios, level >= 2 ? threads : null);
            if (minuteN++ == 0) Log.say(header());
            for (String l : line(m).split("\n")) Log.say(l);
            String g = FrameGap.line(gaps);
            if (g != null) Log.say(g);
            writeCsv(Dirs.out("telemetry.csv"), csvRow(m));
        } catch (Throwable t) { guard.fail(t); }
    }

    private static int minuteN;
}

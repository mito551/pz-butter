package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.util.Locale;

/**
 * gpuStats (ours, a diagnostic): once a minute, one {@code [PZButter] gpu:} line with what the Plan 9 keys did in that minute, to the
 * console and, with frameLog, appended to Zomboid/pzbutter/gpu.out. A key that is off (and never ran) prints "-" in place of its numbers.
 * Render thread, at each swap; the clock is the caller's, so the cadence is testable.
 */
final class GpuStats {
    private GpuStats() {}

    static final Guard guard = new Guard("gpuStats");
    static final long MINUTE_MS = 60_000L;

    /** Where the line goes (tests replace them). */
    static java.util.function.Consumer<String> out = System.out::println;
    static java.util.function.Consumer<String> file = GpuStats::appendToFile;

    private static final int UPLOADS = 0, BYTES = 1, REALLOCS = 2, PASSED = 3, RELEASED = 4, SKIPPED = 5,
        NAMES = 6, FBO = 7, UNIFORM = 8, SHADER = 9, MISMATCH = 10, SAMPLES = 11, STATE = 12, N = 13;

    private static long[] last = new long[N];
    private static double lastSumMs;
    private static final Window minute = new Window(MINUTE_MS);

    static void init() {
        guard.arm();
        minute.reset();
        last = new long[N];
        lastSumMs = 0;
    }

    private static long[] snapshot() {
        long[] s = new long[N];
        s[UPLOADS] = UploadSizer.uploads; s[BYTES] = UploadSizer.bytes; s[REALLOCS] = UploadSizer.reallocs; s[PASSED] = UploadSizer.passed;
        s[RELEASED] = SmartRelease.released; s[SKIPPED] = SmartRelease.skipped;
        s[NAMES] = NoSync.namesPooled; s[FBO] = NoSync.fboAnswered; s[UNIFORM] = NoSync.uniformsAnswered; s[SHADER] = NoSync.programAnswered;
        s[MISMATCH] = NoSync.checker.mismatches;
        s[SAMPLES] = GpuTimer.samples;
        s[STATE] = NoSync.stateAnswered;
        return s;
    }

    /** The line for the minute that ends at {@code nowMs}: the counters' totals minus the previous line's. */
    static String line(long nowMs) {
        long[] cur = snapshot();
        long[] d = new long[N];
        for (int i = 0; i < N; i++) d[i] = Math.max(0, cur[i] - last[i]);
        double ms = GpuTimer.sumMs - lastSumMs;
        last = cur;
        lastSumMs = GpuTimer.sumMs;
        boolean up = UploadSizer.guard.on || cur[UPLOADS] != 0;
        boolean rel = SmartRelease.guard.on || cur[RELEASED] != 0 || cur[SKIPPED] != 0;
        boolean ns = NoSync.guard.on || cur[NAMES] + cur[FBO] + cur[UNIFORM] + cur[SHADER] != 0;
        boolean gpu = GpuTimer.guard.on || cur[SAMPLES] != 0;
        StringBuilder b = new StringBuilder(Log.PREFIX + "gpu: uploads ");
        if (up) b.append(d[UPLOADS]).append(" (").append(Fmt.f1(d[BYTES] / 1048576.0)).append(" MiB, ")
            .append(d[REALLOCS]).append(" storage changes, ").append(d[PASSED]).append(" left to stock)");
        else b.append('-');
        b.append("; textures returned ");
        if (rel) b.append(d[RELEASED]).append(" (").append(d[SKIPPED]).append(" already pooled; ").append(SmartRelease.inUse()).append(')');
        else b.append('-');
        b.append("; names pooled ");
        if (ns) b.append(d[NAMES]);
        else b.append('-');
        b.append("; answers ");
        if (ns) b.append("fbo ").append(d[FBO]).append(" uniform ").append(d[UNIFORM]).append(" shader ").append(d[SHADER])
            .append(NoSync.stateGuard.on || cur[STATE] != 0 ? " viewport/bindings " + d[STATE] : "").append(" (").append(d[MISMATCH]).append(" mismatches)");
        else b.append('-');
        b.append("; gpu ");
        if (gpu && d[SAMPLES] > 0) b.append(Fmt.f1(ms / d[SAMPLES])).append(" ms");
        else b.append('-');
        return b.toString();
    }

    /** Each swap: every 60 s from the first call, prints the line and writes it to gpu.out. */
    static void tick() { tick(System.nanoTime() / 1_000_000L); }

    static void tick(long nowMs) {
        long e = minute.due(nowMs);
        if (e == Window.FIRST) {
            last = snapshot();
            lastSumMs = GpuTimer.sumMs;
            return;
        }
        if (e < 0) return;
        String l = line(nowMs);
        out.accept(l);
        if (Settings.frameLog) file.accept(l);
    }

    private static void appendToFile(String l) {
        try { LogSink.append(Dirs.out("gpu.out"), System.currentTimeMillis() + " " + l); }
        catch (Throwable t) { guard.fail(t); }
    }

    static void resetForTest() {
        guard.on = false;
        minute.reset();
        last = new long[N];
        lastSumMs = 0;
        out = System.out::println;
        file = GpuStats::appendToFile;
    }
}

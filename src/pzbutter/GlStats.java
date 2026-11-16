package pzbutter;

/** The once-a-minute {@code gl:} line from the GL counters' running totals (OWN 2.4). Render thread, at swap end. */
final class GlStats {
    private GlStats() {}

    static final long MINUTE_MS = 60_000L;
    private static long[] prev = new long[GlCounts.N];
    private static long frames, nextMs;
    private static boolean started;
    static java.util.function.Consumer<String> out = Log::say;

    private static long sum(long[] a, int from, int to) { long s = 0; for (int i = from; i <= to; i++) s += a[i]; return s; }

    /** The line without its prefix: deltas between two totals arrays over {@code frames} frames and {@code seconds}. */
    static String line(long[] now, long[] before, long frames, double seconds) {
        long[] d = new long[GlCounts.N];
        for (int i = 0; i < d.length; i++) d[i] = now[i] - before[i];
        double f = Math.max(1, frames), s = Math.max(1e-9, seconds);
        long draws = d[GlCounts.DRAW_ARRAYS] + d[GlCounts.DRAW_ELEMENTS] + d[GlCounts.DRAW_OTHER];
        long tex = sum(d, GlCounts.TEX_BIND_0, GlCounts.TEX_BIND_HIGH);
        long bytes = d[GlCounts.BUFDATA_BYTES] + d[GlCounts.SUBDATA_BYTES], calls = d[GlCounts.BUFDATA_CALLS] + d[GlCounts.SUBDATA_CALLS];
        long state = d[GlCounts.STATE_HIT] + d[GlCounts.STATE_MISS];
        double hitPct = state == 0 ? 0 : 100.0 * d[GlCounts.STATE_HIT] / state;
        return "gl: " + Fmt.f1(draws / f) + " draws/frame, " + Fmt.f1(d[GlCounts.VERTICES] / f) + " verts/frame, "
            + Fmt.f1(d[GlCounts.PROGRAM] / f) + " program switches/frame, " + Fmt.f1(tex / f) + " texture binds/frame, "
            + Fmt.f1(d[GlCounts.UNIFORM_CALLS] / f) + " uniform calls/frame, uploads " + Fmt.f1(bytes / 1e6 / s) + " MB/s in "
            + Fmt.f1(calls / f) + " calls/frame, state hits " + Fmt.f1(hitPct) + " % of " + Fmt.f1(state / f) + "/frame, " + GlBuffers.summary();
    }

    /** Each swap, after GlCounts.swap(): prints the line once a minute. */
    static void tick() { tick(System.nanoTime() / 1_000_000L); }

    static void tick(long nowMs) {
        frames++;
        if (!started) { started = true; nextMs = nowMs + MINUTE_MS; prev = GlCounts.total(); frames = 0; return; }
        if (nowMs < nextMs) return;
        long[] now = GlCounts.total();
        out.accept(line(now, prev, frames, (nowMs - (nextMs - MINUTE_MS)) / 1000.0));
        prev = now;
        frames = 0;
        nextMs = nowMs + MINUTE_MS;
    }
}

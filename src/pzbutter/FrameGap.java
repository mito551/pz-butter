package pzbutter;

/** Frames of 100 ms or more, the largest interval, and the end of the biggest gap of 500 ms or more (ZF 13.3). Main thread writes, the worker reads. */
final class FrameGap {
    private FrameGap() {}

    record Read(long frames, long over100, double maxMs, long gapEndEpochMs, double gapMs) {}

    private static long frames, over100, maxNs, gapEnd, gapNs;

    static synchronized void add(long intervalNs, long endEpochMs) {
        frames++;
        if (intervalNs >= 100_000_000L) over100++;
        if (intervalNs > maxNs) maxNs = intervalNs;
        if (intervalNs >= 500_000_000L && intervalNs > gapNs) { gapNs = intervalNs; gapEnd = endEpochMs; }
    }

    static synchronized Read peek() {
        return new Read(frames, over100, maxNs / 1e6, gapEnd, gapNs / 1e6);
    }

    static synchronized Read readAndReset() {
        Read r = new Read(frames, over100, maxNs / 1e6, gapEnd, gapNs / 1e6);
        frames = over100 = maxNs = gapEnd = gapNs = 0;
        return r;
    }

    static String line(Read r) {
        if (r.gapEndEpochMs() == 0) return null;
        long d = Math.round(r.gapMs());
        return "frame gap start_ms=" + (r.gapEndEpochMs() - d) + " duration_ms=" + d;
    }
}

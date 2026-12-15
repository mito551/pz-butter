package pzbutter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Names the causes of a spike frame from the spans sources report (OWN 4.3). Main-thread spans are summed per category and their
 * union is subtracted from the frame so nesting counts once; other-thread spans arrive through {@link Spans#drainOff()} and, when
 * one straddles a frame boundary, each frame gets only its own part.
 */
final class SpikeAttribution {
    private SpikeAttribution() {}

    private static final int TOP = 3;
    private static final int LINES_PER_MINUTE = 30;

    /** Off-thread spans that have not finished, or have not been counted yet. */
    private static List<Spans.Span> carry = new ArrayList<>(), nextCarry = new ArrayList<>();
    /** This frame's ms per category; the last Result points at it. */
    private static final double[] byCategory = new double[Spans.N];

    private static long minuteNo = Long.MIN_VALUE;
    private static int linesThisMinute;
    private static int spikes;
    private static double spikeFrameMs;
    private static double unexplainedMs;
    private static final double[] minuteCategoryMs = new double[Spans.N];
    private static final int[] minuteTopCause = new int[Spans.N];
    private static int overflowed;
    private static long droppedSum;
    private static long lastDropped;
    private static final List<String> lines = new ArrayList<>();
    private static Result last;

    private static double medianOverride = Double.NaN;
    private static int floorOverride = -1;
    private static int factorOverride = -1;

    /** A spike frame's answer, for tests; null after a frame that was no spike. */
    record Result(long frameNo, double frameMs, int[] top, double[] topMs, String[] topLabels,
            double[] byCategory, double unexplainedMs, boolean spike) {}

    static boolean isSpike(double intervalMs, double medianMs, int floorMs, int factor) {
        return intervalMs > Math.max(floorMs, factor * medianMs);
    }

    /** Main thread, once per frame interval: [startNs, endNs] decides the spike and takes the spans. Ends the span collection. */
    static void frame(long startNs, long endNs, long epochMs, long frameNo) {
        Spans.FrameView view = Spans.frameView();   // live arrays: reset at the end
        try {
            long minute = epochMs / 60_000L;
            if (minute != minuteNo) {
                minuteNo = minute;
                linesThisMinute = 0;
                spikes = 0;
                spikeFrameMs = 0;
                unexplainedMs = 0;
                java.util.Arrays.fill(minuteCategoryMs, 0);
                java.util.Arrays.fill(minuteTopCause, 0);
                overflowed = 0;
                droppedSum = 0;   // lastDropped stays: Spans.dropped counts for the whole session
            }

            double frameMs = (endNs - startNs) / 1e6;
            java.util.Arrays.fill(byCategory, 0);
            for (int i = 0; i < view.count(); i++) {
                long overlap = overlap(startNs, endNs, view.starts()[i], view.ends()[i]);
                if (overlap > 0) byCategory[view.categories()[i]] += overlap / 1e6;
            }
            for (int c = 0; c < Spans.N; c++) byCategory[c] += view.overflowNs()[c] / 1e6;

            List<Spans.Span> next = nextCarry;
            next.clear();
            for (Spans.Span s : carry) {
                long overlap = overlap(startNs, endNs, s.startNs(), s.endNs());
                if (overlap > 0) byCategory[s.category()] += overlap / 1e6;
                if (s.endNs() > endNs) next.add(new Spans.Span(s.category(), Math.max(s.startNs(), endNs), s.endNs()));
            }
            for (Spans.Span s : Spans.drainOff()) {
                long overlap = overlap(startNs, endNs, s.startNs(), s.endNs());
                if (overlap > 0) byCategory[s.category()] += overlap / 1e6;
                if (s.endNs() > endNs) next.add(new Spans.Span(s.category(), Math.max(s.startNs(), endNs), s.endNs()));
            }
            nextCarry = carry;
            carry = next;

            long frameStartEpoch = epochMs - Math.round(frameMs);
            for (AllocGc.GcEvent e : AllocGc.eventsBetween(frameStartEpoch, epochMs)) {
                if (!AllocGc.isPause(e)) continue;
                long a = Math.max(frameStartEpoch, e.startEpochMs());
                long b = Math.min(epochMs, e.startEpochMs() + e.durationMs());
                if (b > a) byCategory[Spans.GC] += b - a;
            }

            overflowed += view.overflow();
            droppedSum += view.dropped() - lastDropped;
            lastDropped = view.dropped();

            int floor = floorOverride >= 0 ? floorOverride : SpikeContext.thresholdMs;
            int factor = factorOverride >= 0 ? factorOverride : 3;
            // the median (a copy and sort of 300 frames) only once the frame is past the floor: below it no median makes a spike
            boolean spike = frameMs > floor
                    && isSpike(frameMs, Double.isNaN(medianOverride) ? FrameWindow.last(300).p50Ms() : medianOverride, floor, factor);

            if (spike) {
                int[] top = new int[TOP];
                double[] topMs = new double[TOP];
                String[] topLabels = new String[TOP];
                top3(byCategory, top, topMs);
                String[] labels = view.labels();
                for (int i = 0; i < TOP; i++) {
                    if (top[i] >= 0) topLabels[i] = labels[top[i]];
                }
                double covered = unionMs(startNs, endNs, view);
                // spans past the frame's cap have a length but no times: they come off as a whole
                for (long ns : view.overflowNs()) covered += ns / 1e6;
                double unexplained = Math.max(0, frameMs - covered);
                last = new Result(frameNo, frameMs, top, topMs, topLabels, byCategory, unexplained, true);

                spikes++;
                spikeFrameMs += frameMs;
                unexplainedMs += unexplained;
                for (int c = 0; c < Spans.N; c++) minuteCategoryMs[c] += byCategory[c];
                if (top[0] >= 0) minuteTopCause[top[0]]++;
                if (linesThisMinute < LINES_PER_MINUTE) {
                    linesThisMinute++;
                    String context = labels[Spans.CONTEXT];
                    String line = spikeLine(frameNo, frameMs, top, topMs, topLabels, unexplained);
                    if (context != null) line += "; context " + context;
                    emit(line);
                }
            } else {
                last = null;
            }
        } catch (Throwable t) {
            Spans.guard.fail(t);
        } finally {
            Spans.resetFrame();
        }
    }

    static String spikeLine(long frameNo, double ms, int[] top, double[] topMs, String[] labels, double unexplained) {
        StringBuilder b = new StringBuilder(96);
        b.append("spike ").append(frameNo).append(' ').append(Fmt.f1(ms)).append(" ms: ");
        boolean first = true;
        for (int i = 0; i < top.length; i++) {
            if (top[i] < 0 || topMs[i] <= 0) continue;
            if (!first) b.append(", ");
            first = false;
            b.append(Spans.NAMES[top[i]]).append(' ').append(Fmt.f1(topMs[i]));
            if (labels != null && i < labels.length && labels[i] != null) b.append(" (").append(labels[i]).append(')');
        }
        double pct = ms <= 0 ? 0 : unexplained / ms * 100;
        b.append("; unexplained ").append(Fmt.f1(unexplained)).append(" (").append(Fmt.f1(pct)).append(" %)");
        return b.toString();
    }

    /** One table for the minute just ended, or an empty list when it held no spike. */
    static List<String> minuteLines() {
        List<String> out = new ArrayList<>();
        if (spikes == 0) return out;
        StringBuilder head = new StringBuilder(64);
        double pct = spikeFrameMs <= 0 ? 0 : unexplainedMs / spikeFrameMs * 100;
        head.append("spikes: ").append(spikes).append(", unexplained ").append(Fmt.f1(pct))
                .append(" % of ").append(Fmt.f1(spikeFrameMs)).append(" ms");
        if (overflowed > 0 || droppedSum > 0) {
            head.append(", ").append(overflowed).append(" overflowed, ").append(droppedSum).append(" dropped");
        }
        List<String> missing = new ArrayList<>(3);
        if (!GlCounts.guard.on) missing.add("gl-upload (glCounters off)");
        if (!AllocGc.gcAvailable) missing.add("gc (telemetryLevel 0)");
        if (!SpikeContext.guard.on) missing.add("context (spikeContext off)");
        if (!missing.isEmpty()) head.append(", not measured: ").append(String.join(", ", missing));
        out.add(head.toString());

        Integer[] order = new Integer[Spans.N];
        for (int i = 0; i < Spans.N; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(minuteCategoryMs[b], minuteCategoryMs[a]));
        for (int c : order) {
            if (minuteCategoryMs[c] <= 0) continue;
            out.add("spikes: " + Spans.NAMES[c] + " " + Fmt.f1(minuteCategoryMs[c]) + " ms, top cause "
                    + minuteTopCause[c] + " times");
        }
        return out;
    }

    static List<String> linesForTest() {
        return lines;
    }

    static Result lastForTest() {
        return last;
    }

    static void thresholdsForTest(double medianMs, int floorMs, int factor) {
        medianOverride = medianMs;
        floorOverride = floorMs;
        factorOverride = factor;
    }

    static void resetForTest() {
        carry.clear();
        minuteNo = Long.MIN_VALUE;
        linesThisMinute = 0;
        spikes = 0;
        spikeFrameMs = 0;
        unexplainedMs = 0;
        java.util.Arrays.fill(minuteCategoryMs, 0);
        java.util.Arrays.fill(minuteTopCause, 0);
        overflowed = 0;
        droppedSum = 0;
        lastDropped = 0;
        lines.clear();
        last = null;
        medianOverride = Double.NaN;
        floorOverride = -1;
        factorOverride = -1;
    }

    private static void emit(String line) {
        if (lines.size() >= 256) lines.remove(0);   // read by tests only
        lines.add(line);
        Log.say(line);
        try {
            if (!Settings.frameLog) return;
            Path f = SpikeContext.spikesPath;
            if (f == null) f = Dirs.out("spikes.out").toPath();
            LogSink.append(f.toFile(), System.currentTimeMillis() + " " + line);
        } catch (Throwable ignored) {
            // Diagnostics never break the frame.
        }
    }

    private static long overlap(long frameStart, long frameEnd, long start, long end) {
        long s = Math.max(frameStart, start);
        long e = Math.min(frameEnd, end);
        return e > s ? e - s : 0;
    }

    private static void top3(double[] byCategory, int[] top, double[] topMs) {
        java.util.Arrays.fill(top, -1);
        for (int k = 0; k < TOP; k++) {
            int best = -1;
            for (int c = 0; c < Spans.N; c++) {
                if (byCategory[c] <= 0) continue;
                boolean used = false;
                for (int i = 0; i < k; i++) used |= top[i] == c;
                if (!used && (best < 0 || byCategory[c] > byCategory[best])) best = c;
            }
            if (best < 0) break;
            top[k] = best;
            topMs[k] = byCategory[best];
        }
    }

    private static double unionMs(long frameStart, long frameEnd, Spans.FrameView view) {
        int n = 0;
        long[] starts = new long[view.count()];
        long[] ends = new long[view.count()];
        for (int i = 0; i < view.count(); i++) {
            long s = Math.max(frameStart, view.starts()[i]);
            long e = Math.min(frameEnd, view.ends()[i]);
            if (e <= s) continue;
            int j = n++;
            while (j > 0 && starts[j - 1] > s) {
                starts[j] = starts[j - 1];
                ends[j] = ends[j - 1];
                j--;
            }
            starts[j] = s;
            ends[j] = e;
        }
        long covered = 0;
        long curStart = 0;
        long curEnd = 0;
        for (int i = 0; i < n; i++) {
            if (i == 0 || starts[i] > curEnd) {
                if (i > 0) covered += curEnd - curStart;
                curStart = starts[i];
                curEnd = ends[i];
            } else if (ends[i] > curEnd) {
                curEnd = ends[i];
            }
        }
        if (n > 0) covered += curEnd - curStart;
        return covered / 1e6;
    }
}

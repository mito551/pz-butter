package pzbutter;

import java.util.Locale;

/** What limits the frame, from the minute's medians (OWN 2.2). Pure; NaN means "not measured". */
final class FrameClass {
    private FrameClass() {}

    static String of(double intervalMs, double mainMs, double submitMs, double gpuMs, double capMs, int boundPct, int freePct) {
        double bound = boundPct / 100.0 * intervalMs, free = freePct / 100.0 * intervalMs;
        boolean gpuKnown = !Double.isNaN(gpuMs);
        if (mainMs >= bound) return "main";
        if (submitMs >= bound) return "render";
        if (gpuKnown && gpuMs >= bound && submitMs < free) return "gpu";
        if (!Double.isNaN(capMs) && Math.abs(intervalMs - capMs) <= 0.05 * capMs && mainMs < free && submitMs < free && (!gpuKnown || gpuMs < free)) return "limited";
        return "mixed";
    }

    private static String r(double v, double intervalMs) {
        return Double.isNaN(v) || intervalMs <= 0 ? "n/a" : String.format(Locale.ROOT, "%.2f", v / intervalMs);
    }

    static String ratios(double intervalMs, double mainMs, double submitMs, double gpuMs, double capMs, int boundPct, int freePct) {
        return "main " + r(mainMs, intervalMs) + " submit " + r(submitMs, intervalMs) + " gpu " + r(gpuMs, intervalMs);
    }
}

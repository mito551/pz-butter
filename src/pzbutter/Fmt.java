package pzbutter;

import java.util.Locale;

/** Number text for diagnostics: always a dot, whatever the system locale. Not for the per-frame log path (LogSink). */
public final class Fmt {
    private Fmt() {}

    public static double toMs(long ns) { return ns / 1e6; }

    public static String ms(long ns) { return String.format(Locale.ROOT, "%.3f", toMs(ns)); }

    public static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }
}

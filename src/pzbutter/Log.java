package pzbutter;

import java.util.Locale;

/** The one owner of the console prefix. Never throws. */
public final class Log {
    public static final String PREFIX = "[PZButter] ";

    private Log() {}

    public static void say(String msg) {
        try { System.out.println(PREFIX + msg); } catch (Throwable ignored) { }
    }

    public static String line(String msg) { return PREFIX + msg; }

    public static void fmt(String format, Object... args) {
        try { say(String.format(Locale.ROOT, format, args)); } catch (Throwable ignored) { }
    }
}

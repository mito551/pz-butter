package pzbutter;

import java.util.Locale;

/** The one owner of the console prefix. Never throws. */
public final class Log {
    public static final String PREFIX = "[PZButter] ";

    private Log() {}

    private static final String DIAG = System.getProperty("pzbutter.diag.file");   // diagnostic only: premain-time lines never reach console.txt

    public static void say(String msg) {
        try { System.out.println(PREFIX + msg); } catch (Throwable ignored) { }
        if (DIAG != null) try { java.nio.file.Files.writeString(java.nio.file.Path.of(DIAG), System.nanoTime() / 1000000 + " " + Thread.currentThread().getName() + " " + PREFIX + msg + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND); } catch (Throwable ignored) { }
    }

    public static String line(String msg) { return PREFIX + msg; }

    public static void fmt(String format, Object... args) {
        try { say(String.format(Locale.ROOT, format, args)); } catch (Throwable ignored) { }
    }
}

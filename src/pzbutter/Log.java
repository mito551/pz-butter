package pzbutter;

import java.util.Locale;

/** The one owner of the console prefix. Never throws. */
public final class Log {
    public static final String PREFIX = "[PZButter] ";

    private Log() {}

    private static final String DIAG = System.getProperty("pzbutter.diag.file");   // diagnostic only: premain-time lines never reach console.txt

    /** Premain lines (C-296): until the game's log takes stdout over they reach nothing under Proton; replayed once it has. */
    private static volatile java.util.List<String> early;

    static void holdEarly() { early = new java.util.concurrent.CopyOnWriteArrayList<>(); }

    /** Prints the held premain lines once, marked, and stops holding. */
    public static void replayEarly() {
        var e = early;
        early = null;
        if (e != null) for (String m : e) try { System.out.println(PREFIX + "premain: " + m); } catch (Throwable ignored) { }
    }

    public static void say(String msg) {
        try { System.out.println(PREFIX + msg); } catch (Throwable ignored) { }
        var e = early;
        if (e != null && e.size() < 500) e.add(msg);
        if (DIAG != null) try { java.nio.file.Files.writeString(java.nio.file.Path.of(DIAG), System.nanoTime() / 1000000 + " " + Thread.currentThread().getName() + " " + PREFIX + msg + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND); } catch (Throwable ignored) { }
    }

    public static String line(String msg) { return PREFIX + msg; }

    public static void fmt(String format, Object... args) {
        try { say(String.format(Locale.ROOT, format, args)); } catch (Throwable ignored) { }
    }
}

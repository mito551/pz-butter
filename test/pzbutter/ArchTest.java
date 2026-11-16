package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Locale;

/** Plan 23: the architecture owners (Log, Dirs, Fmt, Threads, Keys, Features, PatchTable). */
public final class ArchTest {
    private ArchTest() {}

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static String capture(Runnable r) {
        PrintStream old = System.out;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        System.setOut(new PrintStream(b, true));
        try { r.run(); } finally { System.setOut(old); }
        return b.toString();
    }

    static void logSay() {
        check(capture(() -> Log.say("x")).equals("[PZButter] x" + System.lineSeparator()), "logSay");
    }

    static void logLine() { check(Log.line("a b").equals("[PZButter] a b"), "logLine"); }

    static void logFmtIgnoresDefaultLocale() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            check(capture(() -> Log.fmt("%.1f ms", 1.5)).equals("[PZButter] 1.5 ms" + System.lineSeparator()), "logFmtIgnoresDefaultLocale");
        } finally { Locale.setDefault(old); }
    }

    static void guardTripLine() {
        Guard g = new Guard("demo");
        g.on = true;
        String out = capture(() -> { for (int i = 0; i < 5; i++) g.fail(new RuntimeException("boom")); });
        check(out.equals("[PZButter] demo off after repeated failures: java.lang.RuntimeException: boom" + System.lineSeparator()), "guardTripLine: " + out);
        check(!g.on, "guard off");
    }

    public static void run() {
        logSay();
        logLine();
        logFmtIgnoresDefaultLocale();
        guardTripLine();
    }
}

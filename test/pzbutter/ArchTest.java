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

    static void dirsPaths() {
        check(Dirs.out("frames.out").getPath().endsWith("Zomboid/pzbutter/frames.out"), "out");
        check(Dirs.state("preload.log").getPath().endsWith("Zomboid/PZButter/preload.log"), "state");
        check(Dirs.settings().getPath().endsWith("Zomboid/PZButter.properties"), "settings");
        check(!Dirs.out("x").getParentFile().equals(Dirs.state("x").getParentFile()), "two dirs");
        check(Dirs.out("").getPath().endsWith("Zomboid/pzbutter"), "out dir");
    }

    static void appendWrites() throws Exception {
        java.nio.file.Path d = java.nio.file.Files.createTempDirectory("pzbapp");
        java.io.File f = new java.io.File(new java.io.File(d.toFile(), "sub"), "x.out");
        LogSink.append(f, "a");
        LogSink.append(f, "b\nc");
        check(java.nio.file.Files.readString(f.toPath()).equals("a\nb\nc\n"), "appendWrites");
    }

    static void fmtValues() {
        check(Fmt.ms(1_500_000).equals("1.500"), "ms");
        check(Fmt.f1(2.25).equals("2.3"), "f1 " + Fmt.f1(2.25));
        check(Fmt.toMs(2_000_000) == 2.0, "toMs");
    }

    static void fmtIgnoresDefaultLocale() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try { check(Fmt.ms(1_500_000).equals("1.500"), "fmtIgnoresDefaultLocale"); } finally { Locale.setDefault(old); }
    }

    static void threadsMain() throws Exception {
        Thread old = FrameClock.mainThread;
        try {
            FrameClock.mainThread = Thread.currentThread();
            check(Threads.main(), "main true");
            boolean[] other = {true};
            Thread t = new Thread(() -> other[0] = Threads.main());
            t.start(); t.join();
            check(!other[0], "main false elsewhere");
        } finally { FrameClock.mainThread = old; }
    }

    static void threadsUnset() {
        Thread old = FrameClock.mainThread;
        try {
            FrameClock.mainThread = null;
            check(!Threads.main(), "unset main false");
            Threads.assertMain("x");
        } finally { FrameClock.mainThread = old; }
    }

    static void threadsAssert() throws Exception {
        Thread old = FrameClock.mainThread;
        Thread other = new Thread(() -> { try { Thread.sleep(2000); } catch (InterruptedException e) { } });
        other.setDaemon(true);
        other.start();
        try {
            FrameClock.mainThread = other;
            try { Threads.assertMain("x"); check(false, "no throw"); }
            catch (AssertionError e) { check(e.getMessage() != null && e.getMessage().contains("x"), "message"); }
        } finally { FrameClock.mainThread = old; other.interrupt(); }
    }

    static void onTripOnce() {
        int[] n = {0};
        Guard g = new Guard("t1", () -> n[0]++);
        g.on = true;
        capture(() -> { for (int i = 0; i < 7; i++) g.fail(new RuntimeException("e")); });
        check(n[0] == 1 && !g.on, "onTripOnce " + n[0]);
    }

    static void onTripNotWhenOff() {
        int[] n = {0};
        Guard g = new Guard("t2", () -> n[0]++);
        capture(() -> { for (int i = 0; i < 7; i++) g.fail(new RuntimeException("e")); });
        check(n[0] == 0, "onTripNotWhenOff");
    }

    static void onTripThrowsIsSwallowed() {
        Guard g = new Guard("t3", () -> { throw new Error("bad"); });
        g.on = true;
        capture(() -> { for (int i = 0; i < 5; i++) g.fail(new RuntimeException("e")); });
        check(!g.on, "onTripThrowsIsSwallowed");
    }

    static void rearmCountsAgain() {
        Guard g = new Guard("t4");
        g.on = true;
        capture(() -> {
            for (int i = 0; i < 4; i++) g.fail(new RuntimeException("e"));
            g.rearm();
            for (int i = 0; i < 4; i++) g.fail(new RuntimeException("e"));
        });
        check(g.on, "still on");
        capture(() -> g.fail(new RuntimeException("e")));
        check(!g.on, "rearmCountsAgain off");
    }

    static void guardRegistered() {
        Guard g = new Guard("t5");
        check(Guard.ALL.contains(g), "guardRegistered");
    }

    static void forcedAnswers() {
        java.io.File f = SelfTest.write("enabled=true\ninputLatch=true\ngpuMaxFrames=3\nglassTilesPerFrame=false\nvrr=on\ncorePlacement=p\n");
        Settings.force(java.util.List.of("inputLatch", "gpuMaxFrames", "glassTilesPerFrame", "vrr", "corePlacement"));
        check(Settings.forced("inputLatch") && !Settings.flag("inputLatch"), "forced flag");
        check(Settings.flag("glassTilesPerFrame"), "stock-on");
        check(Settings.num("gpuMaxFrames", 0, 0, 8) == 0, "num");
        check(Settings.mode("vrr").equals("off"), "mode");
        check(Settings.text("corePlacement", "d").equals("d"), "text");
        check(!Settings.forced("frameLog"), "not forced");
        Settings.load(f);
        check(!Settings.forced("inputLatch"), "load clears");
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    public static void run() throws Exception {
        forcedAnswers();
        onTripOnce();
        onTripNotWhenOff();
        onTripThrowsIsSwallowed();
        rearmCountsAgain();
        guardRegistered();
        threadsMain();
        threadsUnset();
        threadsAssert();
        fmtValues();
        fmtIgnoresDefaultLocale();
        appendWrites();
        dirsPaths();
        logSay();
        logLine();
        logFmtIgnoresDefaultLocale();
        guardTripLine();
    }
}

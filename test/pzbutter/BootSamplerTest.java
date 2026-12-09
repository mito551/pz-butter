package pzbutter;

/** Plan 30 Task 2: the line format bootstacks.py reads. */
final class BootSamplerTest {
    private BootSamplerTest() {}

    static void run() throws Exception {
        linesParse();
        framesCapped();
        followsMarkThread();
        menuMarked();
    }

    /** Plan 41 Task 4: the main menu places a bootstacks mark, so boot_ab.py can read a menu>world.enter window. */
    static void menuMarked() throws Exception {
        var sw = new java.io.StringWriter();
        BootSampler.openForTest(sw, Thread.currentThread());
        BootDirPatches.onMainMenu();
        assert sw.toString().contains(" menu") : "onMainMenu placed no bootstacks mark: " + sw;
        assert !BootSampler.stoppedForTest() : "the menu mark must not stop the sampler";
        BootSampler.mark("world.enter");
        assert BootSampler.stoppedForTest();
    }

    /** The loading runs on another thread than premain's: the sample target moves to the thread that places a mark. */
    static void followsMarkThread() throws Exception {
        Thread main = Thread.currentThread();
        var sw = new java.io.StringWriter();
        BootSampler.openForTest(sw, main);
        assert BootSampler.target() == main;
        Thread other = new Thread(() -> BootSampler.mark("game.loadMods"), "loader");
        other.start();
        other.join();
        assert BootSampler.target() == other : "target follows the marking thread";
        BootSampler.mark("lua.loadDirBase");   // placed from main again
        assert BootSampler.target() == main;
        assert sw.toString().contains("m ") && sw.toString().contains("game.loadMods");
        BootSampler.mark("world.enter");   // stops
        assert BootSampler.stoppedForTest();
    }

    static StackTraceElement f(String cls, String m) { return new StackTraceElement(cls, m, null, -1); }

    static void linesParse() {
        var st = new StackTraceElement[] { f("a.B", "wait"), f("a.C", "run") };
        assert BootSampler.sampleLine(1234, st).equals("s 1234 a.B.wait;a.C.run") : BootSampler.sampleLine(1234, st);
        assert BootSampler.markLine(77, "zb.loadMods").equals("m 77 zb.loadMods");
        assert BootSampler.sampleLine(5, new StackTraceElement[0]).equals("s 5 ");
    }

    static void framesCapped() {
        var st = new StackTraceElement[40];
        for (int i = 0; i < st.length; i++) st[i] = f("x.Y", "m" + i);
        String line = BootSampler.sampleLine(1, st);
        assert line.split(";").length == 24 && line.startsWith("s 1 x.Y.m0;") && line.endsWith("x.Y.m23") : line;
    }
}

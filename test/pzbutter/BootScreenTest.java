package pzbutter;

/** BootScreen without a GPU: the bar maths, the clock text, and the stage record that survives a boot. */
final class BootScreenTest {
    static void run() throws Exception {
        assert BootScreen.secs(41234).equals("41.2 s") : BootScreen.secs(41234);
        assert BootScreen.tail("abcdefghij", 8).equals("...fghij") : BootScreen.tail("abcdefghij", 8);
        assert BootScreen.tail("abc", 8).equals("abc");

        BootScreen.origin = 0;
        double first = BootScreen.fraction(20_000_000_000L);   // no history: half of the cap after 20 s
        assert Math.abs(first - 0.985 / 2) < 1e-9 : first;

        BootScreen.enter("A", 0);
        BootScreen.enter("B", 2_000_000_000L);
        BootScreen.enter("A", 6_000_000_000L);   // repeated text is numbered, not merged
        BootScreen.save(10_000);
        BootScreen.load();
        BootScreen.resetRun();

        BootScreen.enter("A", 0);
        BootScreen.enter("B", 2_000_000_000L);
        assert Math.abs(BootScreen.fraction(3_000_000_000L) - 0.3) < 1e-9 : "stage B, 1 s in";
        assert Math.abs(BootScreen.fraction(30_000_000_000L) - 0.6) < 1e-9 : "stage B parks at the next stage's start";
        BootScreen.enter("A", 6_000_000_000L);
        assert Math.abs(BootScreen.fraction(7_000_000_000L) - 0.7) < 1e-9 : "second A";
        assert BootScreen.fraction(90_000_000_000L) == 0.985 : "capped";
        BootScreen.enter("new stage", 8_000_000_000L);
        assert BootScreen.cur == -1 && Math.abs(BootScreen.fraction(8_000_000_000L) - 0.8) < 1e-9 : "unknown stage falls back to elapsed";

        // the first stage reaches the screen through the rewritten DoLoadingText, once; the hook on the same method then adds nothing
        BootScreen.resetRun();
        byte[] cf;
        try (var in = ClassLoader.getSystemResourceAsStream("zombie/GameWindow.class")) { cf = in.readAllBytes(); }
        byte[] out = Rewrites.loadingText(cf, ClassLoader.getSystemClassLoader());
        assert out != null && FastTransform.verifyError(out, ClassLoader.getSystemClassLoader()) == null : "DoLoadingText was not rewritten";
        BootScreen.first("Loading Mods");
        BootScreen.stage("Loading Mods");
        assert BootScreen.stages() == 1 && BootScreen.early() : "one stage, drawn by EarlyPen: " + BootScreen.stages();
        BootScreen.init();   // Main.main, later in the same stage
        assert BootScreen.stages() == 1 : "Main.main reported the first stage again";
        BootScreen.first("Loading Translations");
        assert BootScreen.stages() == 2 && !BootScreen.early() : "the second stage is drawn by the game";

        // without the preload Main.main opens the first stage itself
        BootScreen.resetRun();
        BootScreen.init();
        assert BootScreen.stages() == 1 && BootScreen.early();
        BootScreen.stage("Loading Translations");
        assert BootScreen.stages() == 2 && !BootScreen.early();
        BootScreen.guard.on = false;
        BootScreen.resetRun();
        System.out.println("[test] BootScreen ok");
    }
}

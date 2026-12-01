package pzbutter;

/** U1: which images PZViewpointOptimizer takes (docs/specs/PZViewpointOptimizer.md B1). */
final class PzvoYieldTest {
    static void run() {
        check(PzvoYield.takes(1024, 1024, 4, "Tiles2x/Tiles2x1"), "a large flagged pack page is taken");
        check(PzvoYield.takes(512, 512, 0, "media/textures/Body/skin.png"), "512x512 is the smallest taken size");
        check(!PzvoYield.takes(508, 1024, 4, "a/b"), "a side under 512 stays ours");
        check(!PzvoYield.takes(1024, 1022, 4, "a/b"), "a side not a multiple of 4 stays ours");
        check(!PzvoYield.takes(1024, 1024, 4 | 16, "a/b"), "flag 16 stays ours");
        check(!PzvoYield.takes(1024, 1024, 4 | 512, "a/b"), "flag 512 stays ours");
        for (String n : new String[] {"UI/UI0", "UI2/page", "media/ui/x.png", "media/UI_Atlas.png", "IconsMoveables/p", "media/fonts/x.png",
                "a/cursor.png", "a/MASK.png", "media/lut/a.png", "a/noise.png", "x.fnt", "fbo/1", "SteamAvatar1"})
            check(!PzvoYield.takes(1024, 1024, 4, n), "excluded name stays ours: " + n);
        check(PzvoYield.takes(1024, 1024, 4, "media\\textures\\wall.png"), "backslashes are separators");
        check(!PzvoYield.takes(1024, 1024, 4, null) && !PzvoYield.takes(1024, 1024, 4, ""), "no name stays ours");

        java.util.function.BooleanSupplier was = PzvoYield.active;
        try {
            PzvoYield.active = () -> false;
            check(!PzvoYield.yields(1024, 1024, 4, "a/b"), "without the optimizer nothing is yielded");
            PzvoYield.active = () -> true;
            check(PzvoYield.yields(1024, 1024, 4, "a/b"), "with it, a taken image is yielded");
            check(!PzvoYield.yields(256, 256, 4, "a/b"), "with it, a small image stays ours");
            PzvoYield.active = () -> { throw new IllegalStateException("x"); };
            check(!PzvoYield.yields(1024, 1024, 4, "a/b"), "a failing probe yields nothing");
        } finally { PzvoYield.active = was; }
        check(!was.getAsBoolean(), "the real probe is false when the optimizer is not installed");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

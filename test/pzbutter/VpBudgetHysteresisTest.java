package pzbutter;

/** Tests for Task 4.2b ({@link VpBudgetHysteresis}). Run from SelfTest. */
final class VpBudgetHysteresisTest {
    private VpBudgetHysteresisTest() {}

    static void run() throws Exception {
        nearRadiusAlwaysProtectedEvenWhenTight();
        forwardDrivingConeProtected();
        gracePeriodHoldsTwoSecondsAndResetsWhenBackInView();
        tightPoolBypassesGraceForFarChunks();
        rewritesRealViewpointBudgetAndComposesWithChunkWalk();
        VpBudgetHysteresis.resetForTest();
    }

    private static void nearRadiusAlwaysProtectedEvenWhenTight() {
        VpBudgetHysteresis.clear();
        Object lvl = new Object();
        // 20 tiles away (distSq = 400 < 576) is always protected, even when pool is tight
        check(VpBudgetHysteresis.protect(lvl, 400f, 20f, 0f, false, 1f, 0f, true, 1, 0L),
            "within 24 tiles always protected");
    }

    private static void forwardDrivingConeProtected() {
        VpBudgetHysteresis.clear();
        Object lvl = new Object();
        // Camera-relative offsets (ChunkWalk.centreX/Y = chunkCentre - camX/Y):
        // Driving east (+1, 0): chunk at (+60, +10) is 60.8 tiles ahead inside 60 deg cone
        check(VpBudgetHysteresis.protect(lvl, 3700f, 60f, 10f, true, 1f, 0f, true, 1, 0L),
            "forward cone chunk protected (camera-relative offset)");
        // Chunk behind at (-60, 0) is NOT in forward cone -> when tight, allowed to evict
        check(!VpBudgetHysteresis.protect(lvl, 3600f, -60f, 0f, true, 1f, 0f, true, 1, 0L),
            "rear chunk not protected by forward cone");
        // Chunk ahead but > 96 tiles away (+110, 0) is outside cone max range
        check(!VpBudgetHysteresis.protect(lvl, 12100f, 110f, 0f, true, 1f, 0f, true, 1, 0L),
            "beyond 96 tiles not protected by forward cone");
    }

    private static void gracePeriodHoldsTwoSecondsAndResetsWhenBackInView() {
        VpBudgetHysteresis.clear();
        Object lvl = new Object();
        long t0 = 1_000_000_000L;
        // Frame 1 at t0: protected
        check(VpBudgetHysteresis.protect(lvl, 2500f, -50f, -50f, false, 0f, 0f, false, 1, t0),
            "first frame out of view protected");
        // Frame 2 at t0 + 1.5s: still protected
        check(VpBudgetHysteresis.protect(lvl, 2500f, -50f, -50f, false, 0f, 0f, false, 2, t0 + 1_500_000_000L),
            "1.5s out of view still protected");
        // Frame 3 at t0 + 2.1s: grace expired -> allowed to evict
        check(!VpBudgetHysteresis.protect(lvl, 2500f, -50f, -50f, false, 0f, 0f, false, 3, t0 + 2_100_000_000L),
            "past 2s continuous out-of-view allows eviction");

        // Gap in frames (frame 4 was IN view, then frame 5 goes out of view again): timer resets!
        check(VpBudgetHysteresis.protect(lvl, 2500f, -50f, -50f, false, 0f, 0f, false, 5, t0 + 2_500_000_000L),
            "returning into view resets 2s grace timer");
    }

    private static void tightPoolBypassesGraceForFarChunks() {
        VpBudgetHysteresis.clear();
        Object lvl = new Object();
        check(!VpBudgetHysteresis.protect(lvl, 2500f, -50f, -50f, false, 0f, 0f, true, 1, 0L),
            "tight pool allows immediate eviction of far non-cone chunk");
    }

    private static void rewritesRealViewpointBudgetAndComposesWithChunkWalk() throws Exception {
        if (VpJar.missing("VpBudgetHysteresisTest")) return;
        try (var loader = new VpJar.Loader()
                .with(VpBudgetHysteresis.BUDGET, VpBudgetHysteresis::rewriteBudget)
                .with(VpBudgetHysteresis.WALK, VpBudgetHysteresis::rewriteWalk)
                .with(VpChunkWalk.CLS, VpChunkWalk::rewrite)) {
            check(loader.load(VpBudgetHysteresis.BUDGET) != null, "rewritten ChunkBudget loaded");
            check(loader.load(VpBudgetHysteresis.WALK) != null, "rewritten ChunkWalk (composed with VpChunkWalk) loaded");
            check(VpJar.calls(loader.own.get(VpBudgetHysteresis.BUDGET), "begin", "pzbutter/VpBudgetHysteresis", "beginFrame") == 1,
                "beginFrame injected once");
            check(VpJar.calls(loader.own.get(VpBudgetHysteresis.WALK), null, "pzbutter/VpBudgetHysteresis", "shouldProtect") == 2,
                "shouldProtect injected at both ChunkWalk outOfView call sites");
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

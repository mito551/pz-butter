package pzbutter;

/** Tests for Task 4.2a ({@link VpFarDrivePace}). Run from SelfTest. */
final class VpFarDrivePaceTest {
    private VpFarDrivePaceTest() {}

    static void run() throws Exception {
        budgetThrottlesOnlyWhenFastAndNearQueueBacklogged();
        rewritesRealViewpointFarWorldAndProbesChunkBuilds();
        VpFarDrivePace.resetForTest();
    }

    private static void budgetThrottlesOnlyWhenFastAndNearQueueBacklogged() {
        check(VpFarDrivePace.effectiveBudgetMs(2.0f, false, 40) == 2.0f, "on foot keeps stock budget");
        check(VpFarDrivePace.effectiveBudgetMs(2.0f, true, 12) == 2.0f, "at threshold 12 keeps stock budget");
        check(VpFarDrivePace.effectiveBudgetMs(2.0f, true, 13) == 0.5f, "driving fast with >12 queued caps to 0.5 ms");
        check(VpFarDrivePace.effectiveBudgetMs(0.25f, true, 40) == 0.25f, "never raises a lower user budget");
    }

    private static void rewritesRealViewpointFarWorldAndProbesChunkBuilds() throws Exception {
        if (VpJar.missing("VpFarDrivePaceTest")) return;
        try (var loader = new VpJar.Loader().with(VpFarDrivePace.CLS, VpFarDrivePace::rewrite)) {
            Class<?> fw = loader.load(VpFarDrivePace.CLS);
            check(fw != null, "rewritten FarWorld loaded and verified");
            check(VpJar.calls(loader.own.get(VpFarDrivePace.CLS), "updateWorld", "pzbutter/VpFarDrivePace", "budgetMs") == 1,
                "budgetMs call injected once in updateWorld");
            check(VpFarDrivePace.probeQueued(loader), "Profile.chunkWaiting VarHandle resolves against Viewpoint.jar");
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

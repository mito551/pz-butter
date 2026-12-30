package pzbutter;

/** Tests for Task 4.1 ({@link VpDriveAhead}). Run from SelfTest. */
final class VpDriveAheadTest {
    private VpDriveAheadTest() {}

    static void run() throws Exception {
        cutoffWidensOnlyWhenDriving();
        velocityBlendSeedsFromCarAndLeavesFootAlone();
        rewritesRealViewpointWalkAhead();
        VpDriveAhead.resetForTest();
    }

    private static void cutoffWidensOnlyWhenDriving() {
        check(VpDriveAhead.cutoffSq(false, true) == 2500.0f, "off keeps stock 2500");
        check(VpDriveAhead.cutoffSq(true, false) == 2500.0f, "on-foot keeps stock 2500");
        check(VpDriveAhead.cutoffSq(true, true) == 10000.0f, "driving raises cutoff to 10000");
    }

    private static void velocityBlendSeedsFromCarAndLeavesFootAlone() {
        // Below 5 km/h keeps WalkAhead's own estimate
        check(VpDriveAhead.blendVelocity(2.5f, 30f, 3f) == 2.5f, "slow car leaves current alone");
        // Fast car at 30 tiles/s recovers immediately from zeroed velocity
        float v1 = VpDriveAhead.blendVelocity(0f, 30f, 108f);
        float v2 = VpDriveAhead.blendVelocity(v1, 30f, 108f);
        check(Math.abs(v1 - 22.5f) < 0.01f && Math.abs(v2 - 28.125f) < 0.01f, "blends quickly to car velocity: " + v1 + " -> " + v2);
    }

    private static void rewritesRealViewpointWalkAhead() throws Exception {
        if (VpJar.missing("VpDriveAheadTest")) return;
        try (var loader = new VpJar.Loader().with(VpDriveAhead.CLS, VpDriveAhead::rewrite)) {
            Class<?> wa = loader.load(VpDriveAhead.CLS);
            check(wa != null, "rewritten WalkAhead loaded and verified");
            check(VpJar.calls(loader.own.get(VpDriveAhead.CLS), "track", "pzbutter/VpDriveAhead", "cutoffSq") == 1, "cutoffSq call present");
            check(VpJar.calls(loader.own.get(VpDriveAhead.CLS), "track", "pzbutter/VpDriveAhead", "seedVx") == 1, "seedVx call present");
            check(VpJar.calls(loader.own.get(VpDriveAhead.CLS), "track", "pzbutter/VpDriveAhead", "seedVy") == 1, "seedVy call present");
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

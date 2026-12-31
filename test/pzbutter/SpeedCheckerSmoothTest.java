package pzbutter;

/** Tests for Task 3.3 ({@link SpeedCheckerSmooth}). Run from SelfTest. */
final class SpeedCheckerSmoothTest {
    private SpeedCheckerSmoothTest() {}

    static void run() {
        offIsStock();
        hitchBurstSmoothedBelowLimit();
        sustainedSpeedingStillDetected();
        onFootAndResetClearWindow();
        bytecodeRewriteVerifies();
        SpeedCheckerSmooth.resetForTest();
    }

    private static void offIsStock() {
        SpeedCheckerSmooth.resetForTest();
        Object sc = new Object();
        check(SpeedCheckerSmooth.smooth(95f, sc, true, 1000L) == 95f, "off returns raw speed");
    }

    private static void hitchBurstSmoothedBelowLimit() {
        SpeedCheckerSmooth.resetForTest();
        SpeedCheckerSmooth.guard.on = true;
        Object sc = new Object();
        float limit = 70f;
        // Normal driving at 60, then 30 during hitch lag, then 90 catch-up burst -> 3s average is 60 (<= 70)
        float s1 = SpeedCheckerSmooth.smooth(60f, sc, true, 1000L);
        float s2 = SpeedCheckerSmooth.smooth(30f, sc, true, 1000L);
        float s3 = SpeedCheckerSmooth.smooth(90f, sc, true, 1000L);
        check(Math.abs(s1 - 60f) < 0.01f, "s1=" + s1);
        check(Math.abs(s2 - 45f) < 0.01f, "s2=" + s2);
        check(Math.abs(s3 - 60f) < 0.01f && s3 < limit, "catch-up burst smoothed to 60 < limit: " + s3);
    }

    private static void sustainedSpeedingStillDetected() {
        SpeedCheckerSmooth.resetForTest();
        SpeedCheckerSmooth.guard.on = true;
        Object sc = new Object();
        float limit = 70f;
        float s1 = SpeedCheckerSmooth.smooth(100f, sc, true, 1000L);
        float s2 = SpeedCheckerSmooth.smooth(100f, sc, true, 1000L);
        float s3 = SpeedCheckerSmooth.smooth(100f, sc, true, 1000L);
        check(s1 > limit && s2 > limit && s3 > limit, "sustained 100 tiles/s still exceeds limit");
    }

    private static void onFootAndResetClearWindow() {
        SpeedCheckerSmooth.resetForTest();
        SpeedCheckerSmooth.guard.on = true;
        Object sc = new Object();
        SpeedCheckerSmooth.smooth(50f, sc, true, 1000L);
        check(SpeedCheckerSmooth.trackedForTest() == 1, "tracked while driving");
        float foot = SpeedCheckerSmooth.smooth(25f, sc, false, 1000L);
        check(foot == 25f && SpeedCheckerSmooth.trackedForTest() == 0, "on-foot stays stock and clears ring");

        SpeedCheckerSmooth.smooth(50f, sc, true, 1000L);
        SpeedCheckerSmooth.clear(sc);
        check(SpeedCheckerSmooth.trackedForTest() == 0, "reset clears ring");
    }

    private static void bytecodeRewriteVerifies() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes("zombie/characters/NetworkCharacterAI$SpeedChecker.class");
        byte[] out = SpeedCheckerSmooth.rewrite(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null,
            "SpeedChecker rewrite verifies: " + (out == null ? "null" : FastTransform.verifyError(out, l)));
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

package pzbutter;

/** Tests for Task 3.1 ({@link MpChunkPipeline}). Run from SelfTest. */
final class MpChunkPipelineTest {
    private MpChunkPipelineTest() {}

    static void run() {
        limitsToggleWithGuard();
        corridorAcceptsAheadRejectsBehindAndTooFar();
        bytecodeRewriteVerifiesAndComposes();
        MpChunkPipeline.resetForTest();
    }

    private static void limitsToggleWithGuard() {
        MpChunkPipeline.guard.on = false;
        check(MpChunkPipeline.refillFloor() == 20 && MpChunkPipeline.maxPending() == 40, "off keeps stock 20/40");
        MpChunkPipeline.guard.on = true;
        check(MpChunkPipeline.refillFloor() == 48 && MpChunkPipeline.maxPending() == 64, "on widens to 48/64");
    }

    private static void corridorAcceptsAheadRejectsBehindAndTooFar() {
        // Player at chunk (100, 100) = tile (800, 800), driving east at 108 km/h (30 tiles/s), gridWidth=19.
        // Lead = 30 * 1.8 = 54 tiles (~6.75 chunks) -> lead chunk (106, 100).
        check(MpChunkPipeline.inCorridor(112, 100, 800f, 800f, 30f, 0f, 108f, 19),
            "12 chunks ahead along east velocity is accepted");
        check(!MpChunkPipeline.inCorridor(88, 100, 800f, 800f, 30f, 0f, 108f, 19),
            "12 chunks behind is rejected");
        check(!MpChunkPipeline.inCorridor(120, 100, 800f, 800f, 30f, 0f, 108f, 19),
            "beyond MAX_CORRIDOR_DIST (16 chunks) is rejected");
        check(!MpChunkPipeline.inCorridor(112, 100, 800f, 800f, 1f, 0f, 5f, 19),
            "slow vehicle below 15 km/h does not expand corridor");
    }

    private static void bytecodeRewriteVerifiesAndComposes() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes("zombie/iso/WorldStreamer.class");
        byte[] out = MpChunkPipeline.rewrite(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null,
            "WorldStreamer rewrite verifies: " + (out == null ? "null" : FastTransform.verifyError(out, l)));
        check(MpChunkPipeline.rewrite(out, l) == null, "already rewritten returns null");

        // Composes with MpStreamWake, AsyncChunkSave, and LoaderWait on WorldStreamer
        byte[] c1 = MpStreamWake.rewrite(out, l);
        check(c1 != null && FastTransform.verifyError(c1, l) == null, "MpChunkPipeline -> MpStreamWake verifies");
        byte[] c2 = AsyncChunkSave.rewriteStreamer(c1, l);
        check(c2 != null && FastTransform.verifyError(c2, l) == null, "-> AsyncChunkSave verifies");
        byte[] c3 = LoaderWait.streamer(c2, l);
        check(c3 != null && FastTransform.verifyError(c3, l) == null, "-> LoaderWait verifies");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

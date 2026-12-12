package pzbutter;

/** Unit tests for MipTailStreaming: eligibility filter, cold-frame thresholds by pressure level, and bind promotion queueing. */
final class MipTailStreamingTest {
    private MipTailStreamingTest() {}

    static void run() {
        MipTailStreaming.clearForTest();
        try {
            // Eligibility rules
            assert MipTailStreaming.eligible(1024, 1024, "media/textures/vehicles/car.png", false);
            assert !MipTailStreaming.eligible(256, 256, "media/textures/vehicles/small.png", false) : "small textures skipped";
            assert !MipTailStreaming.eligible(1024, 1024, "media/ui/inventory.png", false) : "UI textures skipped";
            assert !MipTailStreaming.eligible(1024, 1024, "media/fonts/main.png", false) : "fonts skipped";
            assert !MipTailStreaming.eligible(1024, 1024, "media/textures/car.png", true) : "pack subtextures skipped";

            // Cold thresholds across HostMemGovernor levels
            assert !MipTailStreaming.isCold(1000, 100, HostMemGovernor.Level.NORMAL);
            assert MipTailStreaming.isCold(20_000, 100, HostMemGovernor.Level.NORMAL);
            assert MipTailStreaming.isCold(4_000, 100, HostMemGovernor.Level.TIGHT);
            assert MipTailStreaming.isCold(800, 100, HostMemGovernor.Level.CRITICAL);

            // Cold scan queues demotion and bind promotes back
            Object fakeTex = new Object();
            MipTailStreaming.guard.on = true;
            MipTailStreaming.registerForTest(fakeTex, "media/textures/vehicles/truck.png", 1024, 1024, 10L);
            assert MipTailStreaming.trackedCount() == 1;
            int q = MipTailStreaming.scanCold(5_000L, HostMemGovernor.Level.TIGHT, 8);
            assert q == 1 && MipTailStreaming.demotedCount() == 1;

            // Binding updates lastBoundFrame and marks for promotion
            MipTailStreaming.onBind(fakeTex);
            assert MipTailStreaming.scanCold(5_001L, HostMemGovernor.Level.TIGHT, 8) == 0 : "already demoted/promoting";
        } finally {
            MipTailStreaming.guard.on = false;
            MipTailStreaming.clearForTest();
        }
    }
}

package pzbutter;

/** Unit tests for VpChunkPacer and Viewpoint ChunkLoads coordination. */
final class VpChunkPacerTest {
    private VpChunkPacerTest() {}

    static void run() throws Exception {
        firstChunkAlwaysPasses();
        urgentPathBypassesBudget();
        nonUrgentHeldWhenBudgetExceeded();
        budgetScalesWithQueueDepthUpToCap();
        frameBudgetDenialHoldsNonUrgent();
        backlogBypassesFrameBudgetButKeepsCap();
        arrivalBurstNeverHolds();
        vpTakingYieldsChunkPacerPoll();
        externalStatsMirrorIntoChunkPacer();
        viewpointJarProbe();
        System.out.println("ok vpChunkPacer");
    }

    static void firstChunkAlwaysPasses() {
        check(!VpChunkPacer.shouldHold(0, 10_000_000L, 5_000_000L, 3_000_000L, 0, 16, false, false, false),
                "first chunk of step always passes");
    }

    static void urgentPathBypassesBudget() {
        check(!VpChunkPacer.shouldHold(3, 12_000_000L, 4_000_000L, 3_000_000L, 0, 16, true, false, false),
                "urgent driving-corridor chunk bypasses time and frame budgets up to cap");
        check(VpChunkPacer.shouldHold(VpChunkPacer.MAX_URGENT_TAKES_PER_STEP, 12_000_000L, 4_000_000L, 3_000_000L, 0, 16, true, false, false),
                "urgent bypass caps at MAX_URGENT_TAKES_PER_STEP so overdue non-urgent chunks cannot flood");
    }

    static void nonUrgentHeldWhenBudgetExceeded() {
        // 2 ms spent + 1.5 ms mean > 3 ms budget -> hold (also stops >150 ms overdue flood)
        check(VpChunkPacer.shouldHold(1, 2_000_000L, 1_500_000L, 3_000_000L, 0, 16, false, false, true),
                "non-urgent chunk held when spent + mean > budget");
        // 1 ms spent + 1 ms mean <= 3 ms budget -> pass
        check(!VpChunkPacer.shouldHold(1, 1_000_000L, 1_000_000L, 3_000_000L, 0, 16, false, false, true),
                "non-urgent chunk passes within budget");
    }

    static void budgetScalesWithQueueDepthUpToCap() {
        check(VpChunkPacer.effectiveBudgetNs(3_000_000L, 0) == 3_000_000L, "zero waiting keeps base budget");
        check(VpChunkPacer.effectiveBudgetNs(3_000_000L, 25) == 5_500_000L, "25 waiting adds 2.5 ms");
        check(VpChunkPacer.effectiveBudgetNs(3_000_000L, 1805) == VpChunkPacer.MAX_BUDGET_NS, "huge backlog caps at 12 ms");
        check(VpChunkPacer.effectiveBudgetNs(15_000_000L, 50) == 15_000_000L, "larger user budget is not lowered");
    }

    static void frameBudgetDenialHoldsNonUrgent() {
        check(VpChunkPacer.shouldHold(1, 500_000L, 500_000L, 3_000_000L, 8, 16, false, false, false),
                "FrameBudget denial holds non-urgent chunk within backlog limit");
    }

    static void backlogBypassesFrameBudgetButKeepsCap() {
        // 40 waiting > 16 limit -> effective budget 7 ms; FrameBudget denial does not starve intake
        check(!VpChunkPacer.shouldHold(1, 4_000_000L, 1_000_000L, 3_000_000L, 40, 16, false, false, false),
                "backlog above limit bypasses FrameBudget denial while under scaled budget");
        // 1805 waiting -> capped at 12 ms so a single step cannot dump the entire queue at once
        check(VpChunkPacer.shouldHold(3, 11_500_000L, 1_000_000L, 3_000_000L, 1805, 16, false, false, false),
                "huge backlog still respects 12 ms per-step ceiling");
    }

    static void arrivalBurstNeverHolds() {
        check(!VpChunkPacer.shouldHold(5, 20_000_000L, 4_000_000L, 3_000_000L, 0, 16, false, true, false),
                "arrivalCatchupBurst lets chunks drain");
    }

    static void vpTakingYieldsChunkPacerPoll() {
        VpChunkPacer.reset();
        ChunkPacer.resetForTest();
        try {
            Object fakeQueue = new Object();
            ChunkPacer.guard.on = true;
            ChunkPacer.inUpdate = true;
            ChunkPacer.enterThread = Thread.currentThread();
            ChunkPacer.queueRef = fakeQueue;
            ChunkPacer.budgetNs = 1_000_000L;
            ChunkPacer.finishedThisFrame = 2;
            ChunkPacer.spentThisFrameNs = 5_000_000L;
            ChunkPacer.meanJoinNs = 1_000_000L;
            FrameClock.frameStartNs = 1L;
            VpChunkPacer.onEntered(true, 12, 100L);
            check(VpChunkPacer.isVpTaking(), "vpTaking set on entered(true)");
            check(!ChunkPacer.onPoll(fakeQueue), "ChunkPacer.onPoll yields while Viewpoint is taking");
            VpChunkPacer.onLeft(200L);
            check(!VpChunkPacer.isVpTaking(), "vpTaking cleared on left");
        } finally {
            VpChunkPacer.reset();
            ChunkPacer.resetForTest();
            FrameClock.frameStartNs = 0L;
        }
    }

    static void externalStatsMirrorIntoChunkPacer() {
        VpChunkPacer.reset();
        ChunkPacer.resetForTest();
        try {
            VpChunkPacer.guard.on = true;
            ChunkPacer.budgetNs = 3_000_000L;
            VpChunkPacer.onEntered(true, 25, 1_000_000L);
            check(ChunkPacer.lastQueueDepth == 25 && ChunkPacer.maxQueueDepth == 25, "queue depth mirrored");
            VpChunkPacer.onNextExit(0, 1_000_000L);
            // 4 ms elapsed during join -> second non-urgent take must be held
            check(VpChunkPacer.onNextEnter(new int[0], new int[0], 0, 5_000_000L), "held after 4 ms join > 3 ms budget");
            check(ChunkPacer.joins == 1 && ChunkPacer.framesHeld == 1, "joins=" + ChunkPacer.joins + " held=" + ChunkPacer.framesHeld);
            VpChunkPacer.onLeft(5_000_000L);
        } finally {
            VpChunkPacer.guard.on = false;
            VpChunkPacer.reset();
            ChunkPacer.resetForTest();
        }
    }

    static void viewpointJarProbe() throws Exception {
        if (VpJar.missing("VpChunkPacerTest")) return;
        VpChunkPacer.resetProbeForTest();
        try (var loader = new VpJar.Loader()) {
            Class<?> cl = loader.load("viewpoint.game.ChunkLoads");
            check(cl.getDeclaredMethod("entered", boolean.class, boolean.class, int.class, float.class, float.class, long.class) != null, "entered signature");
            check(cl.getDeclaredMethod("next", Object[].class, int[].class, int[].class, int.class, long.class).getReturnType() == int.class, "next signature");
            check(cl.getDeclaredMethod("left", long.class) != null, "left signature");
            check(VpChunkPacer.probeOrder(loader), "ChunkLoads.order + ChunkOrder.urgent resolve against Viewpoint.jar");
        } finally {
            VpChunkPacer.resetProbeForTest();
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

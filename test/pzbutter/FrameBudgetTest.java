package pzbutter;

/** Plan 38 T22: the shared deadline. Off, or uncapped: no limit. On and capped: an item that no longer fits before the cap waits. */
final class FrameBudgetTest {
    private FrameBudgetTest() {}

    /** Lanes: priority order, no starvation after an overspend, one active lane gets the whole room. 10 ms room, cap 10 ms. */
    private static void lanes() {
        FrameBudget.Lane BAKE = FrameBudget.Lane.BAKE, CH = FrameBudget.Lane.CHUNK_HANDOFF, SP = FrameBudget.Lane.SPAWN;
        long t0 = 1_000_000_000L, ms = 1_000_000L;
        FrameClock.frameStartNs = t0;
        SlackWork.run(0, 10 * ms + 700_000L);                 // cap 10.7 ms, margin 0.7 ms: room 10 ms at frame start
        FrameBudget.resetForTest();
        FrameBudget.frameStart(t0);
        assert FrameBudget.take(SP, 9 * ms, t0) : "one active lane gets the whole room";
        FrameBudget.resetForTest();
        FrameBudget.frameStart(t0);
        FrameBudget.take(BAKE, 0, t0); FrameBudget.take(SP, 0, t0);   // two active lanes: floor 5 ms each
        assert !FrameBudget.take(SP, 6 * ms, t0) : "the lower lane leaves the higher lane's floor";
        assert FrameBudget.take(BAKE, 9 * ms, t0) : "the higher lane is served first";
        assert FrameBudget.take(SP, 4 * ms, t0);
        FrameBudget.spent(BAKE, 5 * ms);
        assert FrameBudget.take(SP, 4 * ms, t0 + 5 * ms) : "a met floor is no longer reserved";
        FrameBudget.frameStart(t0);                           // next frame: BAKE overspent 3x last frame, SPAWN asked
        FrameBudget.spent(SP, 30 * ms);                       // SPAWN overspends
        FrameBudget.frameStart(t0);
        assert FrameBudget.take(SP, 4 * ms, t0 + 1 * ms) && FrameBudget.take(CH, 4 * ms, t0 + 1 * ms) : "no debt: the overspender still gets its floor";
        FrameBudget.resetForTest();
    }

    static void run() {
        long saved = FrameClock.frameStartNs;
        try {
            SelfTest.load("enabled=true\nslackWork=true\noverrides=+frameBudgetShared\n");
            SlackWork.init();
            SlackWork.reset();
            SlackWork.run(0, 16_666_667L);                         // no producers: only the cap is recorded
            FrameClock.frameStartNs = System.nanoTime() - 15_000_000L;   // 15 ms of a 16.7 ms frame gone, 0.7 ms margin
            assert FrameBudget.take(FrameBudget.Lane.SPAWN, 100_000L) : "0.1 ms still fits";
            assert !FrameBudget.take(FrameBudget.Lane.SPAWN, 5_000_000L) : "5 ms does not";
            assert ChunkPacer.hold(1, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "a second hand-off waits for the next frame";
            assert !ChunkPacer.hold(0, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "the first of a frame always goes";
            assert !ChunkPacer.hold(1, 20, 16, 3_000_000L, 1_000_000L, 4, 2_500_000L) : "20 queued is past the stock limit of 16";
            ChunkPacer.backlogLimit = 24;
            try { assert ChunkPacer.hold(1, 20, 16, 3_000_000L, 1_000_000L, 4, 2_500_000L) : "paced up to the set limit"; }
            finally { ChunkPacer.backlogLimit = 0; }
            lanes();
            SlackWork.uncapped();
            assert FrameBudget.take(FrameBudget.Lane.SPAWN, 5_000_000L) : "uncapped: no limit";
            SelfTest.load("enabled=true\nslackWork=true\n");
            SlackWork.init();
            SlackWork.run(0, 16_666_667L);
            assert FrameBudget.take(FrameBudget.Lane.SPAWN, 5_000_000L) && !ChunkPacer.hold(1, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "key off: as before";
        } finally {
            FrameClock.frameStartNs = saved;
            SlackWork.reset();
            SelfTest.load("enabled=true\n");
            SlackWork.init();
            FrameBudget.guard.arm();
        }
        System.out.println("[FrameBudgetTest] ok");
    }
}

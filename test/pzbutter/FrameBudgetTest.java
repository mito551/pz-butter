package pzbutter;

/** Plan 38 T22: the shared deadline. Off, or uncapped: no limit. On and capped: an item that no longer fits before the cap waits. */
final class FrameBudgetTest {
    private FrameBudgetTest() {}

    static void run() {
        long saved = FrameClock.frameStartNs;
        try {
            Settings.load(SelfTest.write("enabled=true\nslackWork=true\noverrides=+frameBudgetShared\n"));
            SlackWork.init();
            SlackWork.reset();
            SlackWork.run(0, 16_666_667L);                         // no producers: only the cap is recorded
            FrameClock.frameStartNs = System.nanoTime() - 15_000_000L;   // 15 ms of a 16.7 ms frame gone, 0.7 ms margin
            assert FrameBudget.allows(100_000L) : "0.1 ms still fits";
            assert !FrameBudget.allows(5_000_000L) : "5 ms does not";
            assert ChunkPacer.hold(1, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "a second hand-off waits for the next frame";
            assert !ChunkPacer.hold(0, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "the first of a frame always goes";
            SlackWork.uncapped();
            assert FrameBudget.allows(5_000_000L) : "uncapped: no limit";
            Settings.load(SelfTest.write("enabled=true\nslackWork=true\n"));
            SlackWork.init();
            SlackWork.run(0, 16_666_667L);
            assert FrameBudget.allows(5_000_000L) && !ChunkPacer.hold(1, 0, 10, 15_000_000L, 5_000_000L, 0, 0) : "key off: as before";
        } finally {
            FrameClock.frameStartNs = saved;
            SlackWork.reset();
            Settings.load(SelfTest.write("enabled=true\n"));
            SlackWork.init();
            FrameBudget.guard.arm();
        }
        System.out.println("[FrameBudgetTest] ok");
    }
}

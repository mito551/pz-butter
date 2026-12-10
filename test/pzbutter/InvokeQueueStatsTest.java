package pzbutter;

final class InvokeQueueStatsTest {
    static void run() {
        InvokeQueueStats.resetForTest();
        InvokeQueueStats.record(InvokeQueueStats.MAIN, 0);
        InvokeQueueStats.record(InvokeQueueStats.MAIN, 4);
        InvokeQueueStats.record(InvokeQueueStats.MAIN, 40);
        InvokeQueueStats.record(InvokeQueueStats.RENDER, 2);
        String m = InvokeQueueStats.line(InvokeQueueStats.MAIN), r = InvokeQueueStats.line(InvokeQueueStats.RENDER);
        check(m.equals("main 3 flushes, 2 non-empty, max 40, mean of non-empty 22.0, 1 of 32+"), m);
        check(r.equals("render 1 flushes, 1 non-empty, max 2, mean of non-empty 2.0, 0 of 32+"), r);
        InvokeQueueStats.resetForTest();
        InvokeQueueStats.sample(InvokeQueueStats.MAIN);   // off: nothing recorded, nothing thrown
        check(InvokeQueueStats.line(InvokeQueueStats.MAIN).startsWith("main 0 flushes"), "off records nothing");
        System.out.println("[test] InvokeQueueStatsTest ok");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

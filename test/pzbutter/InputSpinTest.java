package pzbutter;

/** inputLatch: the wait spins for about the p90 of the poll's service time before it parks. */
final class InputSpinTest {
    static void run() throws Exception {
        learnsTheP90();
        fastServerNeedsNoPark();
        silentServerIsBounded();
    }

    private static void learnsTheP90() {
        long est = 200_000;
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < 20_000; i++) est = FramePacer.p90Step(est, 100_000 + r.nextInt(400_000));   // uniform 100..500 us: p90 = 460 us
        check(est > 420_000 && est < 500_000, "near the p90: " + est);
        for (int i = 0; i < 20_000; i++) est = FramePacer.p90Step(est, 50_000_000);
        check(est == FramePacer.INPUT_SPIN_MAX_NS, "capped at 1.5 ms: " + est);
        for (int i = 0; i < 20_000; i++) est = FramePacer.p90Step(est, 0);
        check(est >= 0 && est < 20_000, "and falls again: " + est);
    }

    private static void fastServerNeedsNoPark() throws Exception {
        boolean idle = FramePacer.renderIdle;
        try {
            int withoutPark = 0;
            for (int i = 0; i < 40 && withoutPark == 0; i++) {   // a loaded machine may preempt the server on any one try
                FramePacer.renderIdle(true);
                FramePacer.requestPoll(Long.MIN_VALUE + i);
                var started = new java.util.concurrent.CountDownLatch(1);
                Thread server = new Thread(() -> {
                    started.countDown();
                    long until = System.nanoTime() + 100_000;
                    while (System.nanoTime() < until) Thread.onSpinWait();
                    FramePacer.markServed();
                });
                FramePacer.spinNs = FramePacer.INPUT_SPIN_MAX_NS;
                long parks = FramePacer.parks;
                server.start();
                started.await();
                FramePacer.awaitServed(20_000_000L);
                server.join();
                check(!FramePacer.pending(), "served");
                if (FramePacer.parks == parks) withoutPark++;
            }
            check(withoutPark > 0, "an answer within the spin never parks");
        } finally { FramePacer.renderIdle(idle); }
    }

    private static void silentServerIsBounded() {
        boolean idle = FramePacer.renderIdle;
        try {
            FramePacer.renderIdle(true);
            FramePacer.requestPoll(Long.MIN_VALUE + 100);
            FramePacer.spinNs = 200_000;
            long parks = FramePacer.parks, t0 = System.nanoTime();
            FramePacer.awaitServed(2_000_000L);
            long took = System.nanoTime() - t0;
            check(FramePacer.parks > parks && took >= 2_000_000L && took < 200_000_000L, "spins, then parks until the bound: " + took);
            FramePacer.markServed();
        } finally { FramePacer.renderIdle(idle); FramePacer.spinNs = FramePacer.INPUT_SPIN_START_NS; }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("InputSpinTest: " + what); }
}

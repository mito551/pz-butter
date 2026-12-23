package pzbutter;

/** frameThreadsAuto: it settles on the faster way, changes its mind when that changes, and ignores a single slow call. */
public final class BatchPayTest {
    private BatchPayTest() {}

    /** Plays calls with fixed times; the share of calls that used the workers. */
    private static double play(BatchPay.Pay p, int calls, long alone, long workers) {
        int used = 0;
        for (int i = 0; i < calls; i++) { boolean w = p.workers(); if (w) used++; p.took(w, (w ? workers : alone) * 10, 10); }
        return (double) used / calls;
    }

    public static void run() {
        BatchPay.Pay p = new BatchPay.Pay();
        assert play(p, 5000, 300, 100) > 0.98 : "workers are faster";
        play(p, 3000, 100, 300);
        assert play(p, 5000, 100, 300) < 0.02 : "now the game thread is";
        play(p, 3000, 300, 100);
        assert play(p, 5000, 300, 100) > 0.98 : "and back";
        assert play(p, 5000, 98, 100) > 0.98 : "2 % is no reason to change";
        BatchPay.Pay q = new BatchPay.Pay();
        for (int i = 0; i < 600; i++) { boolean w = q.workers(); q.took(w, i == 300 ? 1_000_000 : w ? 1000 : 1500, 10); }
        assert play(q, 2000, 150, 100) > 0.98 : "one slow call decides nothing";
        assert BatchPay.of(i -> { }, 100) != BatchPay.of(i -> { }, 1000) : "small and large batches are told apart";
    }
}

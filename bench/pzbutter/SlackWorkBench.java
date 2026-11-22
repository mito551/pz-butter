package pzbutter;

import java.util.Arrays;

/** Plan 31 R5: SlackWork scheduler cost. Scenarios: idle (nothing pending), fit (jobs always fit), mix (8 producers, some forced). Median of 7 runs, ns per run() call. */
public final class SlackWorkBench {
    static final class P implements SlackWork.Producer {
        int n, age, wait; long cost; final SlackWork.Cost c = new SlackWork.Cost(); static long sink;
        P(int n, long cost, int age, int wait) { this.n = n; this.cost = cost; this.age = age; this.wait = wait; }
        public boolean pending() { return n > 0; }
        public long nextCostNs() { return Math.max(cost, c.estimate()); }
        public int ageFrames() { return age; }
        public int maxWaitFrames() { return wait; }
        public void runOne() { sink += cost; c.learn(cost); if (--n == 0) n = 1_000_000; }
    }

    static long one(String scenario, int calls) {
        SlackWork.reset();
        SlackWork.jobs = SlackWork.forced = SlackWork.failures = 0;
        long[] clock = {0};
        P[] ps;
        switch (scenario) {
            case "idle" -> ps = new P[] {new P(0, 1000, 0, 6), new P(0, 1000, 0, 6)};
            case "fit" -> ps = new P[] {new P(1_000_000, 20_000, 0, 6)};
            default -> { ps = new P[8]; for (int i = 0; i < 8; i++) ps[i] = new P(1_000_000, 30_000 + 90_000L * i, i % 2 * 7, 6); }
        }
        for (P p : ps) SlackWork.register(p);
        long t0 = System.nanoTime();
        for (int i = 0; i < calls; i++) {
            clock[0] = 0;
            SlackWork.run(2_000_000, 8_000_000, () -> clock[0] += 7);
            if ((i & 7) == 7) SlackWork.frameEnd();
        }
        long dt = System.nanoTime() - t0;
        P.sink += SlackWork.jobs + SlackWork.forced;
        return dt / calls;
    }

    public static void main(String[] a) {
        for (String sc : new String[] {"idle", "fit", "mix"}) {
            for (int i = 0; i < 3; i++) one(sc, 20_000);   // warm-up
            long[] r = new long[7];
            for (int i = 0; i < r.length; i++) r[i] = one(sc, 200_000);
            Arrays.sort(r);
            SlackWork.reset();
            System.out.println("slack." + sc + " median_ns_per_run=" + r[3] + " jobs=" + SlackWork.jobs);
        }
        // output check: job and forced counts for a fixed script (must match across variants)
        SlackWork.reset(); SlackWork.jobs = SlackWork.forced = 0;
        long[] clock = {0};
        P[] ps = new P[4];
        for (int i = 0; i < 4; i++) { ps[i] = new P(50, 4_000_000L + 1_000_000L * i, i * 4, 6); SlackWork.register(ps[i]); }
        for (int f = 0; f < 100; f++) { clock[0] = 0; SlackWork.run(4_500_000, 8_000_000, () -> clock[0] += 1000); SlackWork.frameEnd(); }
        System.out.println("slack.check jobs=" + SlackWork.jobs + " forced=" + SlackWork.forced + " ran=" + ps[0].n + "," + ps[1].n + "," + ps[2].n + "," + ps[3].n);
    }
}

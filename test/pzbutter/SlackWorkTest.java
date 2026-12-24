package pzbutter;

final class SlackWorkTest {
    /** A fake producer: n jobs, each costs `cost` ns of fake clock. */
    static final class P implements SlackWork.Producer {
        int n, age, wait = 6, ran; long cost; boolean any; boolean throwing; final long[] clock;
        P(long[] clock, int n, long cost) { this.clock = clock; this.n = n; this.cost = cost; }
        public boolean pending() { return n > 0; }
        public long nextCostNs() { return cost; }
        public int ageFrames() { return age; }
        public int maxWaitFrames() { return wait; }
        public boolean forceAnyFrame() { return any; }
        public void runOne() { if (throwing) throw new IllegalStateException("boom"); n--; ran++; clock[0] += cost; }
    }

    static void run() {
        slackRunsOnlyWhenFits();
        slackForcedOncePerFrame();
        slackForcedLightFrameRule();
        slackForceAnyFrame();
        slackInertUncapped();
        slackJobThrowKeepsProducer();
        costEstimateMeanPeak();
        slackResetsOnWorldExit();
    }

    private static void fresh() { SlackWork.reset(); SlackWork.jobs = SlackWork.forced = SlackWork.failures = 0; }

    static void slackRunsOnlyWhenFits() {
        fresh();
        long[] c = {0};
        P p = new P(c, 10, 300_000);
        SlackWork.register(p);
        SlackWork.run(2_000_000, 8_000_000, () -> c[0]);   // 2 ms left, margin 0.7 ms: 4 jobs of 0.3 ms fit (1.3 ms usable -> 4)
        assert p.ran == 4 : "ran " + p.ran;
        SlackWork.run(500_000, 8_000_000, () -> 0L);        // 0.5 ms left < cost + margin
        assert p.ran == 4 : "nothing fits";
    }

    static void slackForcedOncePerFrame() {
        fresh();
        long[] c = {0};
        P a = new P(c, 5, 50_000_000), b = new P(c, 5, 50_000_000);
        a.age = b.age = 6;
        SlackWork.register(a); SlackWork.register(b);
        SlackWork.run(8_000_000, 8_000_000, () -> 0L);   // light frame: all 8 ms free
        assert a.ran + b.ran == 1 : "one forced";
        SlackWork.run(8_000_000, 8_000_000, () -> 0L);
        assert a.ran + b.ran == 1 : "still one this frame";
        SlackWork.frameEnd();
        SlackWork.run(8_000_000, 8_000_000, () -> 0L);
        assert a.ran + b.ran == 2 : "next frame forces again";
    }

    static void slackForcedLightFrameRule() {
        fresh();
        long[] c = {0};
        P p = new P(c, 5, 50_000_000);
        p.age = 6;
        SlackWork.register(p);
        SlackWork.run(3_000_000, 8_000_000, () -> 0L);   // 3 ms of 8 free: not light, age < 4x
        assert p.ran == 0 : "heavy frame no";
        SlackWork.run(4_000_000, 8_000_000, () -> 0L);   // half free
        assert p.ran == 1 : "half free yes";
        SlackWork.frameEnd();
        p.age = 24;
        SlackWork.run(1_000_000, 8_000_000, () -> 0L);   // 4x the wait
        assert p.ran == 2 : "4x age yes";
    }

    static void slackForceAnyFrame() {
        fresh();
        long[] c = {0};
        P p = new P(c, 5, 50_000_000);
        p.age = 6; p.any = true;
        SlackWork.register(p);
        SlackWork.run(1_000_000, 8_000_000, () -> 0L);
        assert p.ran == 1 : "any frame with slack";
    }

    static void slackInertUncapped() {
        fresh();
        long[] c = {0};
        P p = new P(c, 5, 1);
        SlackWork.register(p);
        SlackWork.run(10_000_000, 0, () -> 0L);
        assert p.ran == 0 && !SlackWork.active() : "uncapped inert";
        SlackWork.run(10_000_000, 8_000_000, () -> 0L);
        assert SlackWork.active() : "cap seen";
    }

    static void slackJobThrowKeepsProducer() {
        fresh();
        long[] c = {0};
        P p = new P(c, 5, 1);
        p.throwing = true;
        SlackWork.register(p);
        java.io.PrintStream saved = System.out;
        System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        try { SlackWork.run(10_000_000, 8_000_000, () -> 0L); SlackWork.run(10_000_000, 8_000_000, () -> 0L); }
        finally { System.setOut(saved); }
        assert SlackWork.failures == 2 : "each throw counted, producer kept: " + SlackWork.failures;
    }

    static void costEstimateMeanPeak() {
        SlackWork.Cost k = new SlackWork.Cost();
        k.learn(1); k.learn(1); k.learn(1); k.learn(10);
        assert k.estimate() >= 10 : "peak " + k.estimate();
        for (int i = 0; i < 60; i++) k.learn(1);
        assert k.estimate() < 10 && k.estimate() >= 1 : "decays " + k.estimate();
    }

    static void slackResetsOnWorldExit() {
        fresh();
        long[] c = {0};
        SlackWork.register(new P(c, 1, 1));
        SlackWork.frameEnd();
        SlackWork.run(10_000_000, 8_000_000, () -> 0L);
        assert SlackWork.stats().equals("slackWork: 1 jobs in 1 frames (0 forced), 0 ended past the frame's time, 0 of them by over 1 ms") : SlackWork.stats();
        SlackWork.reset();
        assert SlackWork.jobs == 0 && SlackWork.frame() == 0 && !SlackWork.active() : "reset";
        P p = new P(c, 1, 1);
        SlackWork.run(10_000_000, 8_000_000, () -> 0L);
        assert p.ran == 0 : "producers gone";
    }
}

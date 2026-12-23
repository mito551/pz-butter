package pzbutter;

/** SquareScheduler: the drain budget follows the shortest native frame, down fast and up slow. */
public final class SquareSchedulerTest {
    private SquareSchedulerTest() {}

    public static void run() {
        startsAtZeroThenSteps();
        stepsDownOnSlowFrames();
        typicalIsMinOfThree();
        minFpsTarget();
        pausedCap();
        arrivalGate();
        bucketRollover();
        floorFollowsSpeed();
    }

    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-9; }

    static void floorFollowsSpeed() {
        assert SquareScheduler.floorMs(0, 80_000, 12, 16) == 0 : "nothing waits";
        assert Math.abs(SquareScheduler.floorMs(700, 80_000, 12, 0) - 0.5) < 0.01 : "standing: the minimum";
        assert Math.abs(SquareScheduler.floorMs(2800, 80_000, 12, 16) - 1.34) < 0.01 : "driving: done within 32 tiles";
        assert Math.abs(SquareScheduler.floorMs(60_000, 80_000, 12, 16) - 4) < 0.01 : "never over 4 ms";
        assert Math.abs(SquareScheduler.floorMs(60_000, 80_000, 6, 16) - 2.1) < 0.01 : "never over 35 % of the frame";
    }

    static void startsAtZeroThenSteps() {
        SquareScheduler s = new SquareScheduler();
        s.observe(16);
        double prev = -1;
        for (int i = 0; i < 10; i++) {
            double b = s.budget(false, true, 10, 0, 0, 4, 256);
            assert b >= prev : "budget only grows on fast frames, " + b + " after " + prev;
            assert b <= 4 : "never over the maximum, " + b;
            prev = b;
        }
        assert near(prev, 4) : "ten fast frames reach the maximum, got " + prev;
        assert near(s.budget(false, true, 10, 0, 0, 4, 256), 4) : "and stay there";
    }

    static void stepsDownOnSlowFrames() {
        SquareScheduler s = new SquareScheduler();
        for (int i = 0; i < 60; i++) s.observe(10);                            // floor 10, target 11
        for (int i = 0; i < 8; i++) s.budget(false, true, 10, 0, 0, 4, 256);   // 0.5 .. 4.0
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 4.0) : "one slow frame among fast ones is typical 10";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 4.0) : "two slow frames among one fast one too";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 3.0) : "three slow frames are typical 20, a quarter less";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 2.0) : "and the next";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 1.0) : "and the next";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 0.0) : "never below zero";
    }

    static void typicalIsMinOfThree() {
        SquareScheduler s = new SquareScheduler();
        s.observe(16);                                    // floor 16, target 17, so 18.5 is slow
        assert near(s.budget(false, true, 2, 0, 0, 4, 256), 0.5) : "a fast frame steps up";
        assert near(s.budget(false, true, 2, 0, 0, 4, 256), 1.0) : "and the next";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 1.5) : "one slow frame among two fast ones is typical 2";
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 2.0) : "two slow frames among one fast one is still typical 2";
        assert near(s.typical(), 2) : "the minimum of 20, 20, 2, got " + s.typical();
        assert near(s.budget(false, true, 20, 0, 0, 4, 256), 1.0) : "three slow frames are typical 20, so it steps down";
    }

    static void minFpsTarget() {
        SquareScheduler s = new SquareScheduler();
        assert near(s.target(60), 1000.0 / 60) : "the player's target with no floor yet, " + s.target(60);
        s.observe(16);
        for (int i = 1; i < 60; i++) s.observe(30);
        assert near(s.floor(), 16) : "the shortest native frame is the floor, " + s.floor();
        assert near(s.target(60), 17.0) : "never closer than a ms above the floor, " + s.target(60);
        assert near(s.target(0), 17.0) : "and the floor alone when no target is set";
    }

    static void pausedCap() {
        SquareScheduler s = new SquareScheduler();
        assert near(s.budget(true, true, 10, 0, 0, 16, 256), 8) : "paused: one playing frame";
        assert near(s.budget(false, false, 10, 0, 0, 4, 256), 4) : "outside a world: the maximum, capped";
        assert s.typical() == Double.POSITIVE_INFINITY : "neither fed the control loop";
    }

    static void arrivalGate() {
        SquareScheduler s = new SquareScheduler();
        s.observe(16);
        for (int i = 0; i < 4; i++) s.budget(false, true, 10, 0, 0, 4, 256);  // 2.0
        assert near(s.budget(false, true, 10, 256, 0, 4, 256), 0) : "a burst of arrivals spends nothing";
        assert near(s.budget(false, true, 10, 0, 0, 4, 256), 3.0) : "and the budget was kept: 2.0 stepped once more";
    }

    static void bucketRollover() {
        SquareScheduler s = new SquareScheduler();
        for (int i = 0; i < 59; i++) s.observe(30);
        assert near(s.floor(), 30) : "the first bucket is the floor, " + s.floor();
        s.observe(12);
        assert near(s.floor(), 12) : "the new bucket starts over, " + s.floor();
        assert s.floor() == 12 : "and the floor follows the new bucket";
    }
}

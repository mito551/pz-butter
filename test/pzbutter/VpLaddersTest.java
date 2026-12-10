package pzbutter;

final class VpLaddersTest {
    static void run() {
        Addons.VP.resetForTest();
        // win(p50, p90, p99, bound): budget 16.7 ms (60 fps), max = p99
        VpLadders.State s = new VpLadders.State();
        VpLadders.step(s, win(20, 22, 25, VpTiers.Feed.GPU), false, 1_000);            // fps 50 < 0.95 x 60
        VpT.near(s.gpu, 0.88, 1e-6, "hot, GPU bound: -0.12");
        VpLadders.step(s, win(18, 19, 22, VpTiers.Feed.GPU), false, 2_000);            // verify: 18 <= 0.95 x 20 -> kept; still hot
        VpT.near(s.gpu, 0.76, 1e-6, "a verified step allows the next one");
        VpLadders.step(s, win(18, 19, 22, VpTiers.Feed.GPU), false, 3_000);            // verify: neither 0.95 x 18 nor 0.90 x 19 reached
        VpT.near(s.gpu, 0.88, 1e-6, "do no harm: reverted");
        VpLadders.step(s, win(20, 22, 25, VpTiers.Feed.GPU), false, 32_999);
        VpT.near(s.gpu, 0.88, 1e-6, "parked 30 s");
        VpLadders.step(s, win(20, 22, 25, VpTiers.Feed.GPU), false, 33_001);
        VpLadders.step(s, win(20, 22, 25, VpTiers.Feed.GPU), false, 34_000);           // second useless step
        VpLadders.step(s, win(20, 22, 25, VpTiers.Feed.GPU), false, 153_999);
        VpT.near(s.gpu, 0.88, 1e-6, "two failures: parked 120 s");
        VpLadders.State big = new VpLadders.State();
        VpLadders.step(big, win(40, 45, 50, VpTiers.Feed.GPU), false, 1_000);          // fps 25 < 0.72 x 60
        VpT.near(big.gpu, 0.78, 1e-6, "much too slow: -0.22");
        VpLadders.State r = new VpLadders.State();
        VpLadders.step(r, win(20, 22, 25, VpTiers.Feed.RCPU), false, 1_000);
        VpT.near(r.rcpu, 0.85, 1e-6, "render CPU: -0.15");
        VpLadders.State m = new VpLadders.State();
        for (int i = 0; i < 4; i++) VpLadders.step(m, win(20 - 2 * i, 22 - 2 * i, 25, VpTiers.Feed.MAIN), false, 1_000 + i * 1_000L);   // each window verifies
        VpT.check(m.throttle == 2, "MAIN: one throttle level per hot window, at most 2");
        VpLadders.State b = new VpLadders.State();
        VpLadders.step(b, win(20, 22, 25, VpTiers.Feed.BALANCED), false, 1_000);
        VpT.near(b.gpu, 0.916, 1e-6, "BALANCED: GPU at 70 %"); VpT.near(b.rcpu, 0.895, 1e-6, "and render CPU at 70 %");
        VpLadders.State c = new VpLadders.State(); c.gpu = 0.5f; c.rcpu = 0.5f; c.throttle = 2;
        for (int i = 0; i < 3; i++) VpLadders.step(c, win(14, 15, 16, VpTiers.Feed.BALANCED), false, 1_000 + i * 1_000L);   // fps 71 > 1.12 x 60, max 16 < 20
        VpT.near(c.gpu, 0.58, 1e-6, "three clean windows: +0.08"); VpT.near(c.rcpu, 0.58, 1e-6, ""); VpT.check(c.throttle == 1, "and one throttle level");
        VpLadders.State v = new VpLadders.State();
        VpLadders.step(v, win(15, 15, 16, VpTiers.Feed.BALANCED), true, 1_000);
        VpT.near(v.gpu, 0.85, 1e-6, "VRAM pressure: GPU -0.15"); VpT.near(v.rcpu, 0.9, 1e-6, "render CPU -0.1 (no do-no-harm check on this step)");
        VpT.near(VpKnobs.throttled(10f, 0.6f, 3.5f), 6f, 1e-6, "x0.6");
        VpT.near(VpKnobs.throttled(5f, 0.6f, 3.5f), 3.5f, 1e-6, "floor");
        VpT.near(VpKnobs.throttled(2f, 0.6f, 3.5f), 2f, 1e-6, "a floor never raises a value");
        System.out.println("LaddersTest ok");
    }

    static VpTiers.Feed.Window win(double p50, double p90, double p99, int bound) {
        return new VpTiers.Feed.Window(1_000L, 16.7, p50, p90, p99, p99, Double.NaN, Double.NaN, Double.NaN, bound);
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}

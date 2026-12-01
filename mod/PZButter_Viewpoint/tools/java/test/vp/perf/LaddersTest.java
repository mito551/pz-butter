package vp.perf;

public class LaddersTest {
    public static void main(String[] args) {
        // win(p50, p90, p99, bound): budget 16.7 ms (60 fps), max = p99
        Ladders.State s = new Ladders.State();
        Ladders.step(s, win(20, 22, 25, Feed.GPU), false, 1_000);            // fps 50 < 0.95 x 60
        T.near(s.gpu, 0.88, 1e-6, "hot, GPU bound: -0.12");
        Ladders.step(s, win(18, 19, 22, Feed.GPU), false, 2_000);            // verify: 18 <= 0.95 x 20 -> kept; still hot
        T.near(s.gpu, 0.76, 1e-6, "a verified step allows the next one");
        Ladders.step(s, win(18, 19, 22, Feed.GPU), false, 3_000);            // verify: neither 0.95 x 18 nor 0.90 x 19 reached
        T.near(s.gpu, 0.88, 1e-6, "do no harm: reverted");
        Ladders.step(s, win(20, 22, 25, Feed.GPU), false, 32_999);
        T.near(s.gpu, 0.88, 1e-6, "parked 30 s");
        Ladders.step(s, win(20, 22, 25, Feed.GPU), false, 33_001);
        Ladders.step(s, win(20, 22, 25, Feed.GPU), false, 34_000);           // second useless step
        Ladders.step(s, win(20, 22, 25, Feed.GPU), false, 153_999);
        T.near(s.gpu, 0.88, 1e-6, "two failures: parked 120 s");
        Ladders.State big = new Ladders.State();
        Ladders.step(big, win(40, 45, 50, Feed.GPU), false, 1_000);          // fps 25 < 0.72 x 60
        T.near(big.gpu, 0.78, 1e-6, "much too slow: -0.22");
        Ladders.State r = new Ladders.State();
        Ladders.step(r, win(20, 22, 25, Feed.RCPU), false, 1_000);
        T.near(r.rcpu, 0.85, 1e-6, "render CPU: -0.15");
        Ladders.State m = new Ladders.State();
        for (int i = 0; i < 4; i++) Ladders.step(m, win(20 - 2 * i, 22 - 2 * i, 25, Feed.MAIN), false, 1_000 + i * 1_000L);   // each window verifies
        T.check(m.throttle == 2, "MAIN: one throttle level per hot window, at most 2");
        Ladders.State b = new Ladders.State();
        Ladders.step(b, win(20, 22, 25, Feed.BALANCED), false, 1_000);
        T.near(b.gpu, 0.916, 1e-6, "BALANCED: GPU at 70 %"); T.near(b.rcpu, 0.895, 1e-6, "and render CPU at 70 %");
        Ladders.State c = new Ladders.State(); c.gpu = 0.5f; c.rcpu = 0.5f; c.throttle = 2;
        for (int i = 0; i < 3; i++) Ladders.step(c, win(14, 15, 16, Feed.BALANCED), false, 1_000 + i * 1_000L);   // fps 71 > 1.12 x 60, max 16 < 20
        T.near(c.gpu, 0.58, 1e-6, "three clean windows: +0.08"); T.near(c.rcpu, 0.58, 1e-6, ""); T.check(c.throttle == 1, "and one throttle level");
        Ladders.State v = new Ladders.State();
        Ladders.step(v, win(15, 15, 16, Feed.BALANCED), true, 1_000);
        T.near(v.gpu, 0.85, 1e-6, "VRAM pressure: GPU -0.15"); T.near(v.rcpu, 0.9, 1e-6, "render CPU -0.1 (no do-no-harm check on this step)");
        T.near(VpKnobs.throttled(10f, 0.6f, 3.5f), 6f, 1e-6, "x0.6");
        T.near(VpKnobs.throttled(5f, 0.6f, 3.5f), 3.5f, 1e-6, "floor");
        T.near(VpKnobs.throttled(2f, 0.6f, 3.5f), 2f, 1e-6, "a floor never raises a value");
        System.out.println("LaddersTest ok");
    }

    static Feed.Window win(double p50, double p90, double p99, int bound) {
        return new Feed.Window(1_000L, 16.7, p50, p90, p99, p99, Double.NaN, Double.NaN, Double.NaN, bound);
    }
}

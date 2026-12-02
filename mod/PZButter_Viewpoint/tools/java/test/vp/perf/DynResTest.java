package vp.perf;

/** Task 15: G5 dynamic resolution controller (pure; spec G5). */
public class DynResTest {
    public static void main(String[] args) throws Exception {
        // win(gpuMs, p50, maxMs, bound): budget 16.7 ms (60 fps)
        DynRes.Controller c = new DynRes.Controller();
        Feed.Window hot = win(16.0, 17, 18, Feed.GPU);                       // gpu > 0.94 x 16.7
        T.check(c.step(hot, 2, false, 3_000) == 100 && c.step(hot, 2, false, 4_500) == 85, "two hot windows: one tier down");
        T.check(c.step(win(14.0, 15, 16, Feed.GPU), 2, false, 6_000) == 85, "verify: gpu 14 <= 0.94 x 16 -> kept");
        DynRes.Controller d = new DynRes.Controller();
        d.step(hot, 2, false, 1_000); d.step(hot, 2, false, 2_000);
        T.check(d.step(hot, 2, false, 3_000) == 100, "no gain after the step: restored");
        d.step(hot, 2, false, 4_000);
        T.check(d.step(hot, 2, false, 5_000) == 100 && d.step(hot, 2, false, 33_001) == 100 && d.step(hot, 2, false, 34_000) == 85, "step-downs blocked 30 s");
        DynRes.Controller u = new DynRes.Controller(); u.pct = 75;
        Feed.Window cool = win(10.0, 14, 16, Feed.GPU);                      // gpu < 0.72 x 16.7, fps 71 > 1.08 x 60, max < 20
        for (int i = 0; i < 5; i++) u.step(cool, 2, false, 1_000 + i * 1_000L);
        T.check(u.pct == 75 && u.step(cool, 2, false, 6_000) == 85, "six cool windows: one tier up");
        DynRes.Controller f = new DynRes.Controller(); f.pct = 75;
        f.step(hot, 2, false, 1_000);
        T.check(f.step(hot, 2, false, 2_000) == 75, "floor 75 on GPU tier 2");
        DynRes.Controller g = new DynRes.Controller(); g.pct = 75;
        g.step(hot, 1, false, 1_000);
        T.check(g.step(hot, 1, false, 2_000) == 67, "floor 67 on GPU tiers 0-1");
        T.check(c.step(hot, 2, true, 99_000) == 100, "locked: 100 %");
        T.check(DynRes.locked(true, 0, false, true) && DynRes.locked(false, 1, false, true) && DynRes.locked(false, 0, true, true) && !DynRes.locked(false, 1, false, false), "Iris always locks; upscaler and frame gen lock while frame-gen safe");
        T.near(DynRes.effective(0.9f, 75), 0.75, 1e-6, "min(user, controller)");
        T.near(DynRes.effective(0.6f, 85), 0.6, 1e-6, "the user's lower scale wins");
        System.out.println("DynResTest ok");
        // Task 16: the scale reaches fit and comes back bit for bit (jar-gated)
        boolean jar = true;
        try { Class.forName("viewpoint.platform.Pipeline"); } catch (ClassNotFoundException e) { jar = false; }
        if (jar) {
            DynRes.bind();
            sun.misc.Unsafe uw = unsafe();
            Class<?> pc = Class.forName("viewpoint.platform.Pipeline");
            Object lib = pc.getField("LIBRARY").get(null);
            long off = uw.objectFieldOffset(pc.getDeclaredField("renderScale"));
            uw.putInt(lib, off, 100);
            DynRes.setPct(75);
            DynRes.swapIn(lib);
            T.check(uw.getInt(lib, off) == 75, "fit sees the reduced scale");
            DynRes.swapOut();
            T.check(uw.getInt(lib, off) == 100, "bits restored after fit");
            DynRes.reset();
            DynRes.swapIn(lib);
            T.check(uw.getInt(lib, off) == 100, "reset returns to 100 per cent");
            DynRes.swapOut();
        }
    }

    static sun.misc.Unsafe unsafe() throws Exception {
        java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    static Feed.Window win(double gpuMs, double p50, double maxMs, int bound) {
        return new Feed.Window(1_000L, 16.7, p50, p50, p50, maxMs, Double.NaN, gpuMs, Double.NaN, bound);
    }
}

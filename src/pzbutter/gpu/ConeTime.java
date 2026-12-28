package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** devConeTime: what the view cone costs the graphics card. Its one draw call a frame runs between two time stamps; the mean is logged once a minute. */
@On(Threads.Kind.ANY)
public final class ConeTime {
    private ConeTime() {}

    static final Guard guard = Guard.auto("devConeTime");
    private static final int RING = 4;
    static int[] ids;                       // begin and end of the last four frames
    private static final boolean[] stamped = new boolean[RING];
    private static long frame, nextNs;
    static double sumMs;
    static int n;

    /** Render thread: the draw call starts; reads the stamps of four frames ago. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean begin() {
        if (ids == null && !GpuTimer.q.capable()) return false;
        Threads.assertRender("devConeTime");
        if (ids == null) ids = GpuTimer.q.gen(RING * 2);
        int s = (int) (frame % RING);
        if (stamped[s] && GpuTimer.q.available(ids[2 * s + 1])) { sumMs += (GpuTimer.q.value(ids[2 * s + 1]) - GpuTimer.q.value(ids[2 * s])) / 1e6; n++; }
        GpuTimer.q.stamp(ids[2 * s]);
        return true;
    }

    /** The draw call is over. */
    @Guarded(value = "guard", check = true)
    public static void end() {
        int s = (int) (frame++ % RING);
        GpuTimer.q.stamp(ids[2 * s + 1]);
        stamped[s] = true;
        long now = System.nanoTime();
        if (now - nextNs < 0 || n == 0) return;
        Log.fmt("devConeTime: %.3f ms of the graphics card's time a frame (%d frames)", sumMs / n, n);
        nextNs = now + 60_000_000_000L;   // the first line comes with the first reading
        sumMs = n = 0;
    }

    @Patch(className = "zombie.vispoly.VisibilityPolygon2$Drawer", methodName = "render")
    @Uses({"devConeTime"})
    @On(Threads.Kind.RENDER)
    public static class Draw {
        @Patch.OnEnter
        public static void enter(@Patch.Local("c") boolean c) { c = begin(); }
        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit(@Patch.Local("c") boolean c) { if (c) end(); }
    }
}

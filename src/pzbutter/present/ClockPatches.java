package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** frameClockSmooth (Plan 10b Task 6): FPSTracking.frameStep sets GameTime.fpsMultiplier = 60 / instant fps (112-119, cap 5.0 at 128-139). */
@Uses({"present"})
@On(Threads.Kind.ANY)
public final class ClockPatches {
    private ClockPatches() {}

    public static void init() { Features.run("FrameGrid", FrameGrid::init); }

    /** FPSTracking.frameStep exit (GameWindow.frameStep 32, game thread). dtNs is its return value: the frame's nanoTime delta; it writes fpsMultiplier only when dtNs > 0. */
    public static void onExit(long dtNs) {
        WindowPump.mark(); // windowPump: every finished frame marks the game thread alive
        if (!FrameGrid.guard.on || dtNs <= 0) return;
        try {
            Thread m = FrameClock.mainThread;
            if (m != null && Thread.currentThread() != m) return;
            if (!DisplayPolicy.bindCaps()) {
                Log.say("frameClockSmooth off: cap inputs cannot be bound");
                FrameGrid.guard.on = false;
                return;
            }
            boolean vsync = DisplayPolicy.vsyncEnabled(), vrr = Boolean.TRUE.equals(DisplayPolicy.vrrActive());
            int refresh = DisplayPolicy.refreshHz;
            long period = FrameGrid.periodNs(vsync, vrr, refresh, DisplayPolicy.rawUncapped(), DisplayPolicy.rawLockFps());
            zombie.GameTime gt = zombie.GameTime.instance;
            if (gt == null) return;
            gt.fpsMultiplier = FrameGrid.snap(gt.fpsMultiplier, period, FrameGrid.quantized(vsync, vrr, refresh));
            if (period > 0 || FrameGrid.predict) FrameGrid.minute(System.nanoTime());
        } catch (Throwable t) {
            FrameGrid.guard.fail(t);
        }
    }

    @Patch(className = "zombie.FPSTracking", methodName = "frameStep")
    public static class FrameStep {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Return long dtNs) { ClockPatches.onExit(dtNs); }
    }

    static void resetForTest() {
        FrameGrid.resetForTest();
    }
}

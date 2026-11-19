package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Plan 24b hooks that only register a thread with a telemetry reader. */
@Uses({"telemetryLevel"})
@On(Threads.Kind.ANY)
public final class TelemetryPatches {
    private TelemetryPatches() {}

    /** The lighting thread's run loop: its allocation is read from the main thread's frame end. */
    public static void onLightingRun() {
        try { AllocGc.watch(AllocGc.LIGHTING, Thread.currentThread()); } catch (Throwable t) { Telemetry.guard.fail(t); }
    }

    /**
     * SpriteRenderer.buildStateDrawBuffer entry, render thread: the BEFORE_UI mark. postRender builds the UI state's draw buffer first and
     * the world's second, so this entry is the UI/world boundary: segments 1 and 2 stay n/a, segment 3 is the world pass (its bakes included).
     */
    public static void onWorldBuild() {
        try { if (GpuTimer.segmentsOn && Threads.render()) GpuTimer.mark(GpuTimer.BEFORE_UI); } catch (Throwable t) { GpuTimer.guard.fail(t); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "buildStateDrawBuffer")
    @On(Threads.Kind.RENDER)
    public static class WorldBuild {
        @Patch.OnEnter
        public static void enter() { onWorldBuild(); }
    }

    @Patch(className = "zombie.iso.LightingThread", methodName = "runInner")
    public static class LightingRun {
        @Patch.OnEnter
        public static void enter() { onLightingRun(); }
    }
}

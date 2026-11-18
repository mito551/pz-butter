package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Plan 24b hooks that only register a thread with a telemetry reader. */
@Uses({"telemetryLevel"})
@On(Threads.Kind.ANY)
public final class TelemetryPatches {
    private TelemetryPatches() {}

    /** The lighting thread's run loop: its allocation is read from the main thread's frame end. */
    public static void onLightingRun() {
        try { AllocGc.watch(AllocGc.LIGHTING, Thread.currentThread()); } catch (Throwable t) { AllocGc.guard.fail(t); }
    }

    /** SpriteRenderer.buildStateUIDrawBuffer entry, render thread: the BEFORE_UI mark (the UI state's draw buffer is built first in postRender). */
    public static void onUiBuild() {
        try { if (GpuTimer.segmentsOn && Threads.render()) GpuTimer.mark(GpuTimer.BEFORE_UI); } catch (Throwable t) { GpuTimer.guard.fail(t); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "buildStateUIDrawBuffer")
    @On(Threads.Kind.RENDER)
    public static class UiBuild {
        @Patch.OnEnter
        public static void enter() { onUiBuild(); }
    }

    @Patch(className = "zombie.iso.LightingThread", methodName = "runInner")
    public static class LightingRun {
        @Patch.OnEnter
        public static void enter() { onLightingRun(); }
    }
}

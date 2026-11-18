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

    @Patch(className = "zombie.iso.LightingThread", methodName = "runInner")
    public static class LightingRun {
        @Patch.OnEnter
        public static void enter() { onLightingRun(); }
    }
}

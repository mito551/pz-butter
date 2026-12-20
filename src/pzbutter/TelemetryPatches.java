package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Plan 24b hooks that only register a thread with a telemetry reader. */
@Uses({"telemetryLevel", "spikeSpans"})
@On(Threads.Kind.ANY)
public final class TelemetryPatches {
    private TelemetryPatches() {}

    /** The lighting thread's run loop: its allocation is read from the main thread's frame end. */
    public static void onLightingRun() {
        try { AllocGc.watch(AllocGc.LIGHTING, Thread.currentThread()); } catch (Throwable t) { Telemetry.guard.fail(t); }
        if (Spans.guard.on) { lightThread = Thread.currentThread(); lightStartNs = System.nanoTime(); }
    }

    private static long lightStartNs;
    private static Thread lightThread;

    /**
     * Display.sync exit: runInner opens with the lighting frame cap's sleep, which is not lighting work, so the span restarts after it.
     * The span still ends at runInner's exit, after the pass waits (13 ms sleeps) for the main thread to take its result; the work itself
     * is one native call, which advice cannot reach.
     */
    public static void onSyncExit() {
        if (lightStartNs != 0 && Thread.currentThread() == lightThread) lightStartNs = System.nanoTime();
    }

    public static void onLightingDone() {
        try { if (Spans.guard.on && lightStartNs != 0) Spans.addOff(Spans.LIGHTING, lightStartNs, System.nanoTime()); }
        catch (Throwable t) { Spans.guard.fail(t); }
        lightStartNs = 0;
    }

    /**
     * SpriteRenderer.buildStateDrawBuffer entry, render thread: the BEFORE_UI mark. postRender builds the UI state's draw buffer first and
     * the world's second, so this entry is the UI/world boundary: segments 1 and 2 stay n/a, segment 3 is the world pass (its bakes included).
     */
    @Guarded("GpuTimer.guard")
    public static void onWorldBuild() {
        if (GpuTimer.segmentsOn && Threads.render()) GpuTimer.mark(GpuTimer.BEFORE_UI);
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "buildStateDrawBuffer")
    @On(Threads.Kind.RENDER)
    @Uses({"telemetryLevel", "spikeSpans", "bakeBudgetGpu"})
    public static class WorldBuild {
        @Patch.OnEnter
        public static void enter() { onWorldBuild(); }
    }

    @Patch(className = "zombie.iso.LightingThread", methodName = "runInner")
    public static class LightingRun {
        @Patch.OnEnter
        public static void enter() { onLightingRun(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onLightingDone(); }
    }
}

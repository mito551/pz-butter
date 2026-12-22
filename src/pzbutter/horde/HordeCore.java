package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import java.util.List;

/**
 * Core glue: the per-zombie field, the frame the schedulers share and the world-exit release list
 * (pz-horde's CoreHooks, Frame and World; its agent, switch and metrics layers are pz-butter's own).
 */
public final class HordeCore {
    private HordeCore() {}

    public static final pzbutter.Guard guard = new pzbutter.Guard("horde");

    /** The frame count the scheduler's own startFrame ticks; sched and render read it for lastFrame and due. */
    public static int frame;

    /** Grows whenever the horde gates change: consumers drop their caches (Panels, the weather mask). */
    public static volatile int epoch;

    private record Bye(String module, Runnable r) {}
    private static final List<Bye> BYE = new ArrayList<>();

    /** A module releases its world and video-memory references at the next world exit. */
    public static synchronized void onExit(String module, Runnable r) { BYE.add(new Bye(module, r)); }

    public static void init() {
        guard.arm();
        Tab.refresh();
        ZState.initField();
    }

    /** resetForReuse: the zombie's state goes with it. */
    public static void reuse(Object zombie) { ZState.clear(zombie); }

    /** MovingObjectUpdateScheduler.startFrame: the frame the schedulers count by. */
    public static void startFrame(Object scheduler) { frame++; }

    /** The end of IngameState.exit: every module's release runs; one that throws never stops the rest. */
    public static synchronized void exit(Object state) {
        for (Bye b : BYE) {
            try { b.r().run(); }
            catch (Throwable t) { guard.fail(t); }
        }
        pzbutter.Log.say("horde: world exit, its data released");
    }
}

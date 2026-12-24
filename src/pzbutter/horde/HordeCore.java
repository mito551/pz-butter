package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).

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

    public static void init() {
        guard.arm();
        Tab.refresh();
        ZState.initField();
    }

    /** resetForReuse: the zombie's state goes with it. */
    public static void reuse(Object zombie) { ZState.clear(zombie); }

    /** MovingObjectUpdateScheduler.startFrame: the frame the schedulers count by. */
    public static void startFrame(Object scheduler) { frame++; }
}

package pzbutter;

/**
 * P7: wt.atmospherics.Main.tick runs Simulation.build on every call, though Simulation.advance steps only at 30 Hz. Run it
 * about 30 times a second: our own 30 Hz accumulator (capped at one step of backlog) decides, so 60 fps runs every second
 * tick and 45 fps two of three, never dropping below 30 Hz above 30 fps. tick takes dt from its own lastTick, so skipped
 * calls lose no simulated time. Update thread only (inside Main's monitor).
 */
public final class AtmTickRate {
    private AtmTickRate() {}

    public static final AddonGate gate = AddonGate.held(AtmGateConfig.CFG, "tickRate");

    static final long STEP = 33_333_333L;
    private static boolean init;
    private static long last, acc;

    public static boolean skip(long nowNs) {
        if (!gate.on) return false;
        if (!init) { init = true; last = nowNs; acc = 0; return false; }
        acc += nowNs - last;
        last = nowNs;
        if (acc < STEP) return true;
        acc = Math.min(acc - STEP, STEP);
        return false;
    }

    /** Forget the clock (tests). */
    public static void reset() { init = false; }
}

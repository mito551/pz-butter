package pzbutter;

import java.lang.invoke.VarHandle;

/**
 * P3: world.Renderer.capture re-copies the simulation under the Main lock every rendered frame. Skip it while
 * (Simulation.tick, cell, Main.epoch) equal the last capture's key and Renderer.capturedFrame still holds what that capture
 * wrote. This is a lossy 30 Hz governor, not an exact skip: Main.step runs Simulation.build on every Lua tick, and build reads
 * the continuous player position (ground fade distance, slot 15), advances mud, tracks and smoke rows, and Main.copy adds
 * sim.pz to every row; inside one cell those updates reach the renderer only at the simulation's 30 Hz step. Held until the
 * in-game check (fade ring while walking slowly at 144 fps, stairs); if it steps, add a quarter-tile position term to the key.
 * Render thread only.
 */
public final class AtmCaptureGate {
    private AtmCaptureGate() {}

    public static final AddonGate gate = AddonGate.held(AtmGateConfig.CFG, "captureGate");

    private static boolean have;
    private static long lastTick, lastEpoch, lastCaptured;
    private static int lastX, lastY;

    public static boolean skip(long tick, int cellX, int cellY, long epoch, long capturedNow) {
        return gate.on && have && tick == lastTick && cellX == lastX && cellY == lastY && epoch == lastEpoch && capturedNow == lastCaptured;
    }

    public static void ran(long tick, int cellX, int cellY, long epoch, long capturedAfter) {
        lastTick = tick; lastX = cellX; lastY = cellY; lastEpoch = epoch; lastCaptured = capturedAfter;
        have = true;
    }

    // Target state, reached by VarHandle once.
    private static VarHandle STARTED, SIM, TICK, PX, PY, EPOCH, CAPTURED;
    private static volatile boolean bound;
    /** Key read on entry, recorded on exit when the original ran. */
    private static long kTick, kEpoch;
    private static int kX, kY;
    /** The entry read a key; false before the mod has started, so the exit records nothing. */
    private static boolean keyed;

    private static boolean bind() {
        if (bound) return true;
        try {
            Class<?> main = AddonGate.cls("wt.atmospherics.world.Main");
            Class<?> sim = AddonGate.cls("wt.atmospherics.world.Simulation");
            Class<?> renderer = AddonGate.cls("wt.atmospherics.world.Renderer");
            STARTED = AddonGate.staticField(main, "started", boolean.class);
            SIM = AddonGate.staticField(main, "sim", sim);
            EPOCH = AddonGate.staticField(main, "epoch", long.class);
            TICK = AddonGate.field(sim, "tick", long.class);
            PX = AddonGate.field(sim, "px", float.class);
            PY = AddonGate.field(sim, "py", float.class);
            CAPTURED = AddonGate.staticField(renderer, "capturedFrame", long.class);
            bound = true;
        } catch (Throwable t) {
            gate.off("lookup: " + t);
        }
        return bound;
    }

    /** OnEnter: true to skip. Never skips before the mod has started (the original then captures every frame). */
    public static boolean enter() {
        if (!gate.on || !bind()) return false;
        keyed = false;
        if (!(boolean) STARTED.getVolatile()) { have = false; return false; }
        Object s = SIM.get();
        kTick = (long) TICK.get(s);
        kX = (int) Math.floor((float) PX.get(s));
        kY = (int) Math.floor((float) PY.get(s));
        kEpoch = (long) EPOCH.getVolatile();
        keyed = true;
        return skip(kTick, kX, kY, kEpoch, (long) CAPTURED.get());
    }

    /** OnExit after the original ran. */
    public static void exit() {
        if (!gate.on || !bound || !keyed) return;
        ran(kTick, kX, kY, kEpoch, (long) CAPTURED.get());
    }
}

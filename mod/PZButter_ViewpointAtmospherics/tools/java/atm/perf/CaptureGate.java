package atm.perf;

import java.lang.invoke.VarHandle;

/**
 * P3: world.Renderer.capture re-copies the simulation under the Main lock every rendered frame, though the simulation changes
 * only at its own step or when the player crosses a cell. Skip it while (Simulation.tick, cell, Main.epoch) equal the last
 * capture's key and Renderer.capturedFrame still holds what that capture wrote (drawRoofs resets it to force a recapture).
 * Render thread only.
 */
public final class CaptureGate {
    private CaptureGate() {}

    public static final Gate gate = Gate.held("captureGate");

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

    private static boolean bind() {
        if (bound) return true;
        try {
            Class<?> main = Gate.cls("wt.atmospherics.world.Main");
            Class<?> sim = Gate.cls("wt.atmospherics.world.Simulation");
            Class<?> renderer = Gate.cls("wt.atmospherics.world.Renderer");
            STARTED = Gate.staticField(main, "started", boolean.class);
            SIM = Gate.staticField(main, "sim", sim);
            EPOCH = Gate.staticField(main, "epoch", long.class);
            TICK = Gate.field(sim, "tick", long.class);
            PX = Gate.field(sim, "px", float.class);
            PY = Gate.field(sim, "py", float.class);
            CAPTURED = Gate.staticField(renderer, "capturedFrame", long.class);
            bound = true;
        } catch (Throwable t) {
            gate.off("lookup: " + t);
        }
        return bound;
    }

    /** OnEnter: true to skip. Never skips before the mod has started (the original then captures every frame). */
    public static boolean enter() {
        if (!gate.on || !bind()) return false;
        if (!(boolean) STARTED.getVolatile()) { have = false; return false; }
        Object s = SIM.get();
        kTick = (long) TICK.get(s);
        kX = (int) Math.floor((float) PX.get(s));
        kY = (int) Math.floor((float) PY.get(s));
        kEpoch = (long) EPOCH.getVolatile();
        return skip(kTick, kX, kY, kEpoch, (long) CAPTURED.get());
    }

    /** OnExit after the original ran. */
    public static void exit() {
        if (!gate.on || !bound) return;
        ran(kTick, kX, kY, kEpoch, (long) CAPTURED.get());
    }
}

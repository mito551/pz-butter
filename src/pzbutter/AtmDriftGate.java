package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;

/**
 * P6: SnowDrifts.rebuild (both copies) rebuilds the whole drift grid on a plain 0.25 s timer. Skip it while what it reads is
 * unchanged: the player's 4-tile cell (its own origin), the drifts object's smoothed wind angle in 10 degree steps (and whether
 * it is above its calm threshold), snow depth in 0.01 steps, the drift setting and the ground sampler; the original still runs at
 * least every 2 s. Not in the key: the squares' wood-edge flags (a scan), so a change there can lag by those 2 s.
 * A grid that reset() cleared (originX = MIN_VALUE) is never skipped.
 */
public final class AtmDriftGate {
    private AtmDriftGate() {}

    public static final AddonGate gate = AddonGate.held(AtmGateConfig.CFG, "driftGate");

    static final long FLOOR_MS = 2000;
    static final int CALM = Integer.MIN_VALUE;

    private static final class Last { int x, y, wind, depth; boolean on; Object ground; long ms; }
    private static final IdentityHashMap<Object, Last> last = new IdentityHashMap<>();

    public static synchronized boolean skip(Object drifts, int cellX, int cellY, int windDeg10, int depthCenti,
            boolean driftsOn, Object ground, long nowMs) {
        if (!gate.on) return false;
        Last l = last.get(drifts);
        return l != null && l.x == cellX && l.y == cellY && l.wind == windDeg10 && l.depth == depthCenti && l.on == driftsOn && l.ground == ground
                && nowMs - l.ms < FLOOR_MS;
    }

    public static synchronized void ran(Object drifts, int cellX, int cellY, int windDeg10, int depthCenti,
            boolean driftsOn, Object ground, long nowMs) {
        Last l = last.computeIfAbsent(drifts, k -> new Last());
        l.x = cellX; l.y = cellY; l.wind = windDeg10; l.depth = depthCenti; l.on = driftsOn; l.ground = ground; l.ms = nowMs;
    }

    /** rebuild shapes drifts only when its `wind` is above 1; below that the angle does not matter. */
    public static int windKey(float wx, float wy, float wind) {
        return wind > 1f ? (int) Math.round(Math.toDegrees(Math.atan2(wy, wx)) / 10) : CALM;
    }

    static int cell(float p) { return Math.floorDiv((int) Math.floor(p), 4); }

    static int depthKey(float depth) { return Math.round(depth * 100); }

    /** VarHandles for one copy (top-level or world) of SnowDrifts and its Simulation. */
    private static final class Inputs {
        final VarHandle originX, wx, wy, wind, px, py, depth, enabled, ground;

        Inputs(String drifts, String sim, String settings) throws ReflectiveOperationException {
            Class<?> d = AddonGate.cls(drifts), s = AddonGate.cls(sim);
            originX = AddonGate.field(d, "originX", int.class);
            wx = AddonGate.field(d, "wx", float.class);
            wy = AddonGate.field(d, "wy", float.class);
            wind = AddonGate.field(d, "wind", float.class);
            px = AddonGate.field(s, "px", float.class);
            py = AddonGate.field(s, "py", float.class);
            depth = AddonGate.field(s, "snowDepth", float.class);
            enabled = AddonGate.staticField(AddonGate.cls(settings), "enabled", boolean[].class);
            ground = AddonGate.staticField(d, "ground", AddonGate.cls(drifts + "$Ground"));
        }

        /** Settings.enabled[2] is the switch both rebuild copies read (bytecode, 0.2.19). */
        boolean driftsOn() { return ((boolean[]) enabled.get())[2]; }

        Object sampler() { return (Object) ground.getVolatile(); }
    }

    private static Inputs top, world;
    private static boolean topFailed, worldFailed;

    private static synchronized Inputs inputs(boolean w) {
        if (w ? world != null : top != null) return w ? world : top;
        if (w ? worldFailed : topFailed) return null;
        try {
            if (w) world = new Inputs("wt.atmospherics.world.SnowDrifts", "wt.atmospherics.world.Simulation", "wt.atmospherics.world.Settings");
            else top = new Inputs("wt.atmospherics.SnowDrifts", "wt.atmospherics.Simulation", "wt.atmospherics.Settings");
        } catch (Throwable t) {
            if (w) worldFailed = true; else topFailed = true;
            gate.off("lookup: " + t);
        }
        return w ? world : top;
    }

    /** OnEnter: true to skip. */
    public static boolean enter(boolean w, Object drifts, Object sim) {
        if (!gate.on || drifts == null || sim == null) return false;
        Inputs in = inputs(w);
        if (in == null || (int) in.originX.get(drifts) == Integer.MIN_VALUE) return false;
        return skip(drifts, cell((float) in.px.get(sim)), cell((float) in.py.get(sim)),
                windKey((float) in.wx.get(drifts), (float) in.wy.get(drifts), (float) in.wind.get(drifts)),
                depthKey((float) in.depth.get(sim)), in.driftsOn(), in.sampler(), System.nanoTime() / 1_000_000);
    }

    /** OnExit after the original ran: the key is read after it, so a first-time seeding of the wind counts. */
    public static void exit(boolean w, Object drifts, Object sim) {
        if (!gate.on || drifts == null || sim == null) return;
        Inputs in = inputs(w);
        if (in == null) return;
        ran(drifts, cell((float) in.px.get(sim)), cell((float) in.py.get(sim)),
                windKey((float) in.wx.get(drifts), (float) in.wy.get(drifts), (float) in.wind.get(drifts)),
                depthKey((float) in.depth.get(sim)), in.driftsOn(), in.sampler(), System.nanoTime() / 1_000_000);
    }
}

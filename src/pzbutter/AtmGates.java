package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ViewpointAtmospherics mod patch state and gates: frame counter, uniform-once, capture gate, drift gate,
 * tick-rate accumulator, Access.type cache, SnowActors early-out, and SnowMotion animationCondition gate.
 */
public final class AtmGates {
    private AtmGates() {}

    /** Rendered-frame counter, advanced by Viewpoint's FrameUniforms.set (render thread). */
    public static final class Frame {
        private Frame() {}
        public static volatile long no;
        public static void next() { no++; }
    }

    /** P10: SnowMotion.animationCondition returns arg2 unchanged for non-IsoPlayer characters (proven on first 5000). */
    public static final class AnimCond {
        private AnimCond() {}
        public static final AddonGate gate = AddonGate.held(Addons.ATM, "animCond");
        public static final AddonCheck check = new AddonCheck(gate, 5000);
        public static boolean predictsUnchanged(boolean player) { return !player; }
    }

    /** P8: Access.type(String) (both copies) Class.forName cache, proven against first 5000 answers. */
    public static final class TypeCache {
        public static final TypeCache TOP = new TypeCache("typeCache.top"), WORLD = new TypeCache("typeCache.world");
        public final AddonGate gate;
        public final AddonCheck check;
        private final ConcurrentHashMap<String, Class<?>> map = new ConcurrentHashMap<>();

        public TypeCache(String name) {
            gate = new AddonGate(Addons.ATM, name);
            check = new AddonCheck(gate, 5000);
        }

        public Class<?> get(String name) { return name == null ? null : map.get(name); }
        public void put(String name, Class<?> c) { if (name != null && c != null) map.put(name, c); }
    }

    /** P7: wt.atmospherics.Main.tick 30 Hz accumulator. */
    public static final class TickRate {
        private TickRate() {}
        public static final AddonGate gate = AddonGate.held(Addons.ATM, "tickRate");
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

        public static void reset() { init = false; }
    }

    /** P9: world.SnowActors.capture pure early-out before Main monitor. */
    public static final class ActorsEarlyOut {
        private ActorsEarlyOut() {}
        public static final AddonGate gate = new AddonGate(Addons.ATM, "actorsEarlyOut");
        static final String ZOMBIE = "zombie.characters.IsoZombie";

        public static boolean skip(boolean flag, boolean active, String characterClass, Object tag) {
            return !(flag && active && ZOMBIE.equals(characterClass) && "LAST".equals(String.valueOf(tag)));
        }

        private static VarHandle SIM;
        private static MethodHandle ACTIVE;
        private static volatile boolean bound;

        private static boolean bind() {
            if (bound) return true;
            try {
                Class<?> main = AddonGate.cls("wt.atmospherics.world.Main");
                Class<?> sim = AddonGate.cls("wt.atmospherics.world.Simulation");
                Class<?> actors = AddonGate.cls("wt.atmospherics.world.SnowActors");
                SIM = AddonGate.staticField(main, "sim", sim);
                ACTIVE = MethodHandles.privateLookupIn(actors, MethodHandles.lookup())
                        .findStatic(actors, "active", MethodType.methodType(boolean.class, sim))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                bound = true;
            } catch (Throwable t) {
                gate.off("lookup: " + t);
            }
            return bound;
        }

        public static boolean enter(Object character, Object tag, boolean flag) throws Throwable {
            if (!gate.on || !bind()) return false;
            Object sim = SIM.get();
            boolean active = (boolean) ACTIVE.invokeExact(sim);
            return skip(flag, active, character == null ? null : character.getClass().getName(), tag);
        }
    }

    /** P1: each per-bind uniform handler uploads once per program per frame. Render thread only: no locking. */
    public static final class UniformOnce {
        private UniformOnce() {}
        public static final AddonGate gate = AddonGate.held(Addons.ATM, "uniformOnce");
        public static final int FOLIAGE = 0, CLOUDS = 1, LIGHTING = 2, TREES = 3, COLOUR = 4;

        @SuppressWarnings("unchecked")
        private static final IdentityHashMap<Object, Boolean>[] done = new IdentityHashMap[5];
        private static final long[] frameOf = new long[5];
        static {
            for (int i = 0; i < done.length; i++) { done[i] = new IdentityHashMap<>(); frameOf[i] = Long.MIN_VALUE; }
        }

        private static final MethodType HAS = MethodType.methodType(boolean.class, String.class);
        private static final ClassValue<MethodHandle> hasOf = new ClassValue<>() {
            @Override protected MethodHandle computeValue(Class<?> c) {
                try { return MethodHandles.publicLookup().findVirtual(c, "has", HAS); } catch (Throwable t) { return null; }
            }
        };

        private static IdentityHashMap<Object, Boolean> frame(int slot, long frame) {
            IdentityHashMap<Object, Boolean> m = done[slot];
            if (frameOf[slot] != frame) { m.clear(); frameOf[slot] = frame; }
            return m;
        }

        public static boolean seen(int slot, Object program, long frame) {
            return frame(slot, frame).put(program, Boolean.TRUE) != null;
        }

        public static boolean wet(Object program) {
            MethodHandle has = hasOf.get(program.getClass());
            if (has == null) return true;
            try { return (boolean) has.invoke(program, "uImmersiveWet"); } catch (Throwable t) { return true; }
        }

        public static boolean skip(int slot, Object program, long frame) {
            if (!gate.on || program == null) return false;
            if (slot != COLOUR) return seen(slot, program, frame);
            IdentityHashMap<Object, Boolean> m = frame(COLOUR, frame);
            Boolean wet = m.get(program);
            if (wet == null) { m.put(program, wet(program)); return false; }
            return !wet;
        }
    }

    /** P3: world.Renderer.capture gated by (Simulation.tick, cell, Main.epoch, capturedFrame). Render thread only. */
    public static final class CaptureGate {
        private CaptureGate() {}
        public static final AddonGate gate = AddonGate.held(Addons.ATM, "captureGate");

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

        private static VarHandle STARTED, SIM, TICK, PX, PY, EPOCH, CAPTURED;
        private static volatile boolean bound;
        private static long kTick, kEpoch;
        private static int kX, kY;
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

        public static void exit() {
            if (!gate.on || !bound || !keyed) return;
            ran(kTick, kX, kY, kEpoch, (long) CAPTURED.get());
        }
    }

    /** P6: SnowDrifts.rebuild gated by cell, wind, snowDepth, enabled, ground sampler and 2 s floor. */
    public static final class DriftGate {
        private DriftGate() {}
        public static final AddonGate gate = AddonGate.held(Addons.ATM, "driftGate");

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

        public static int windKey(float wx, float wy, float wind) {
            return wind > 1f ? (int) Math.round(Math.toDegrees(Math.atan2(wy, wx)) / 10) : CALM;
        }

        static int cell(float p) { return Math.floorDiv((int) Math.floor(p), 4); }
        static int depthKey(float depth) { return Math.round(depth * 100); }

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

        public static boolean enter(boolean w, Object drifts, Object sim) {
            if (!gate.on || drifts == null || sim == null) return false;
            Inputs in = inputs(w);
            if (in == null || (int) in.originX.get(drifts) == Integer.MIN_VALUE) return false;
            return skip(drifts, cell((float) in.px.get(sim)), cell((float) in.py.get(sim)),
                    windKey((float) in.wx.get(drifts), (float) in.wy.get(drifts), (float) in.wind.get(drifts)),
                    depthKey((float) in.depth.get(sim)), in.driftsOn(), in.sampler(), System.nanoTime() / 1_000_000);
        }

        public static void exit(boolean w, Object drifts, Object sim) {
            if (!gate.on || drifts == null || sim == null) return;
            Inputs in = inputs(w);
            if (in == null) return;
            ran(drifts, cell((float) in.px.get(sim)), cell((float) in.py.get(sim)),
                    windKey((float) in.wx.get(drifts), (float) in.wy.get(drifts), (float) in.wind.get(drifts)),
                    depthKey((float) in.depth.get(sim)), in.driftsOn(), in.sampler(), System.nanoTime() / 1_000_000);
        }
    }
}

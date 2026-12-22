package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.vehicles.BaseVehicle;

/** ViewpointImmersiveWeathers (Vehicle Handling) mod patch state: state dedup, occupied sleep, uniform state, draw gate, door filter. */
public final class VhState {
    private VhState() {}

    /** P3: StructuralNetwork.capture state deduplication with 2 s keep-alive. */
    public static final class Dedup {
        public static final AddonGate gate = new AddonGate(Addons.VH, "stateDedup");
        static final long KEEP_ALIVE_MS = 2000;

        private record Sent(String state, long at, int times) {}
        private static final Map<Object, Sent> last = new WeakHashMap<>();

        private Dedup() {}

        public static synchronized String filter(Object car, String state, long nowMs) {
            Sent s = last.get(car);
            boolean same = s != null && s.state.equals(state);
            if (same && s.times >= 2 && nowMs >= s.at && nowMs - s.at < KEEP_ALIVE_MS) return null;
            last.put(car, new Sent(state, nowMs, same ? 2 : 1));
            return state;
        }
    }

    /** C2 (on since 2026-12-22, C-372: S6 with a parked driven car, 24 solver substeps a frame -> 0): allow parked rigs (engine off or running steadily, speed under 1 km/h) with neutral driver controls to sleep. */
    public static final class OccupiedSleep {
        public static final AddonGate gate = new AddonGate(Addons.VH, "occupiedSleep");
        public static Thread scanning;

        private OccupiedSleep() {}

        public static boolean hide(boolean scanning, String name, Object driver, boolean quiet) {
            return scanning && driver != null && quiet && "getDriver".equals(name);
        }

        public static boolean neutral(float steering, boolean forward, boolean backward, boolean brake, boolean handbrake) {
            return steering == 0f && !forward && !backward && !brake && !handbrake;
        }

        /** C-372 task 2d: off (Idle) or running steadily; starting, stalling and shutting down still wake the rig. */
        public static boolean engineSettled(BaseVehicle.engineStateTypes st) {
            return st == BaseVehicle.engineStateTypes.Idle || st == BaseVehicle.engineStateTypes.Running;
        }

        /** Parked: under 1 km/h. The mod's own sleep test (every node under 0.035) still has the last word. */
        public static boolean parked(float kmh) { return Math.abs(kmh) < 1f; }

        public static boolean quiet(Object car) {
            if (!(car instanceof BaseVehicle v) || !engineSettled(v.getEngineState()) || !parked(v.getCurrentSpeedKmHour())) return false;
            zombie.core.physics.CarController c = v.getController();
            if (c == null) return true;
            zombie.core.physics.CarController.ClientControls k = c.clientControls;
            return k == null || neutral(k.steering, k.forward, k.backward, k.brake, k.shift);
        }
    }

    /** Snapshot of Viewpoint program's uniform cache used while DrawGate proves itself. */
    public static final class UniformState {
        private record Shape(Class<?> program, VarHandle values, VarHandle floats, VarHandle ints) {}
        private record Copy(float[][] floats, Integer[] ints) {}
        private static volatile Shape shape;

        private UniformState() {}

        public static Object capture(Object program) {
            try {
                Shape s = shape;
                if (s == null || s.program != program.getClass()) shape = s = shape(program.getClass());
                Object u = s.values.get(program);
                if (u == null) return null;
                float[][] f = (float[][]) s.floats.get(u);
                Integer[] i = (Integer[]) s.ints.get(u);
                float[][] fc = f == null ? null : new float[f.length][];
                if (f != null) for (int k = 0; k < f.length; k++) fc[k] = f[k] == null ? null : f[k].clone();
                return new Copy(fc, i == null ? null : i.clone());
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        private static Shape shape(Class<?> pc) throws ReflectiveOperationException {
            java.lang.reflect.Field vf = pc.getDeclaredField("values");
            Class<?> uc = vf.getType();
            VarHandle values = MethodHandles.privateLookupIn(pc, MethodHandles.lookup()).unreflectVarHandle(vf);
            MethodHandles.Lookup ul = MethodHandles.privateLookupIn(uc, MethodHandles.lookup());
            return new Shape(pc, values, ul.findVarHandle(uc, "floats", float[][].class), ul.findVarHandle(uc, "ints", Integer[].class));
        }

        public static boolean same(Object a, Object b) {
            if (!(a instanceof Copy x) || !(b instanceof Copy y)) return false;
            return Arrays.deepEquals(trim(x.floats), trim(y.floats)) && Arrays.equals(trim(x.ints), trim(y.ints));
        }

        private static <T> T[] trim(T[] a) {
            if (a == null) return null;
            int n = a.length;
            while (n > 0 && a[n - 1] == null) n--;
            return Arrays.copyOf(a, n);
        }
    }

    /** C1: skip redundant zero SoftBody.uniforms calls on the same program/thread once proven. */
    public static final class DrawGate {
        public static final AddonGate gate = new AddonGate(Addons.VH, "drawGate");
        public static final AddonCheck check = new AddonCheck(gate, 2000);
        // ponytail: thread map is never pruned; only the render thread (and short-lived test threads) ever land here
        private static final Map<Thread, Object[]> LAST = new ConcurrentHashMap<>();
        public static final int RECHECK = 4096;
        private static int skippable;

        private DrawGate() {}

        public static boolean skipThis() { return ++skippable % RECHECK != 0; }

        private static final class H {
            static final MethodHandle SNAP;
            static final MethodHandle BIND;
            static {
                try {
                    MethodType t = MethodType.methodType(Object.class, Object.class, int.class);
                    MethodHandles.Lookup self = MethodHandles.lookup();
                    Class<?> sr = AddonGate.cls("wt.immersive.StructuralRender");
                    Class<?> sb = AddonGate.cls("wt.immersive.SoftBody");
                    Method ms = sr.getDeclaredMethod("snapshot", Object.class, int.class);
                    Method mb = sb.getDeclaredMethod("binding", Object.class, int.class);
                    SNAP = MethodHandles.privateLookupIn(sr, self).unreflect(ms).asType(t);
                    BIND = MethodHandles.privateLookupIn(sb, self).unreflect(mb).asType(t);
                } catch (ReflectiveOperationException e) {
                    throw new ExceptionInInitializerError(e);
                }
            }
        }

        public static boolean zero(Object draws, int index) throws Throwable {
            Object s = (Object) H.SNAP.invokeExact(draws, index);
            Object b = (Object) H.BIND.invokeExact(draws, index);
            return s == null && b == null;
        }

        public static boolean repeat(Object program, boolean zero) {
            Object[] last = LAST.get(Thread.currentThread());
            return zero && last != null && last[0] == program && (Boolean) last[1];
        }

        public static void record(Object program, boolean zero) {
            if (!zero) LAST.clear();
            LAST.put(Thread.currentThread(), new Object[] {program, zero});
        }
    }

    /** C4 (held): filter far-away door-generation bumps so distant doors do not rebuild vehicle terrain windows. */
    public static final class DoorFilter {
        public static final AddonGate gate = AddonGate.held(Addons.VH, "doorFilter");
        public static final DoorFilter it = new DoorFilter();
        static final double RADIUS = 34;

        private boolean started;
        private long lastRaw, filtered;
        private int near, far;

        public synchronized void event(boolean isNear) {
            if (isNear) near++;
            else far++;
        }

        public synchronized long read(long raw) {
            if (!started) { started = true; lastRaw = filtered = raw; near = far = 0; return raw; }
            long d = raw - lastRaw;
            if (d != 0 && !(near == 0 && d == far)) filtered++;
            lastRaw = raw;
            near = far = 0;
            return filtered;
        }

        public static boolean near(double x, double y, double[] cars) {
            for (int i = 0; i + 1 < cars.length; i += 2)
                if (Math.abs(x - cars[i]) <= RADIUS && Math.abs(y - cars[i + 1]) <= RADIUS) return true;
            return false;
        }

        private static final class H {
            static final VarHandle RIGS, CAR, ENTRY_SQUARE;
            static {
                try {
                    Class<?> sv = AddonGate.cls("wt.immersive.StructuralVehicles"), rig = AddonGate.cls("wt.immersive.StructuralVehicles$Rig");
                    RIGS = MethodHandles.privateLookupIn(sv, MethodHandles.lookup()).findStaticVarHandle(sv, "rigs", rig.arrayType());
                    CAR = AddonGate.field(rig, "car", Object.class);
                    Class<?> entry = AddonGate.cls("wt.atmospherics.world.DoorPhysics$Entry");
                    ENTRY_SQUARE = AddonGate.field(entry, "square", IsoGridSquare.class);
                } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
            }
        }

        static double[] cars() {
            Object[] rigs = (Object[]) H.RIGS.getVolatile();
            if (rigs == null) return new double[0];
            double[] out = new double[rigs.length * 2];
            int n = 0;
            for (Object r : rigs) {
                if (r != null && H.CAR.get(r) instanceof BaseVehicle v) { out[n++] = v.getX(); out[n++] = v.getY(); }
            }
            return n == out.length ? out : Arrays.copyOf(out, n);
        }

        public static void door(IsoObject o) {
            IsoGridSquare sq = o == null ? null : o.getSquare();
            it.event(sq == null || near(sq.getX(), sq.getY(), cars()));
        }

        public static void entry(Object e) {
            IsoGridSquare sq = e == null ? null : (IsoGridSquare) H.ENTRY_SQUARE.get(e);
            it.event(sq == null || near(sq.getX(), sq.getY(), cars()));
        }
    }
}

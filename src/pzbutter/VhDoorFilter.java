package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.vehicles.BaseVehicle;

/**
 * C4 (held): with Atmospherics installed, the vehicle mod rebuilds a driven car's whole 50 x 50 terrain window
 * (StructuralWorld, ~2401 squares) whenever `WeatherLink.doorGeneration()` changes, and Atmospherics bumps that counter
 * for every door toggled anywhere (IsoDoor.setOpen, IsoDoor.toggleDoubleDoor, IsoThumpable.ToggleDoorActual, its own
 * DoorPhysics.dirty). The same four methods are hooked here, so each bump pairs with a door position. The value the
 * vehicle mod reads moves unless the raw change is exactly the number of doors seen far from every rig; anything
 * unexplained moves it, as stock would.
 */
public final class VhDoorFilter {
    public static final AddonGate gate = AddonGate.held(VhGateConfig.CFG, "doorFilter");
    public static final VhDoorFilter it = new VhDoorFilter();
    /** Window half-size 25 + recentre slack 5 + margin. */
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

    /** cars: x, y pairs. */
    public static boolean near(double x, double y, double[] cars) {
        for (int i = 0; i + 1 < cars.length; i += 2)
            if (Math.abs(x - cars[i]) <= RADIUS && Math.abs(y - cars[i + 1]) <= RADIUS) return true;
        return false;
    }

    // ---- reading the live rigs and door squares (target reached by class name) ----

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
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    /** A door object toggled by the game. A door with no square is counted near (moves the generation, as stock). */
    public static void door(IsoObject o) {
        IsoGridSquare sq = o == null ? null : o.getSquare();
        it.event(sq == null || near(sq.getX(), sq.getY(), cars()));
    }

    /** An Atmospherics door entry marked dirty. */
    public static void entry(Object e) {
        IsoGridSquare sq = e == null ? null : (IsoGridSquare) H.ENTRY_SQUARE.get(e);
        it.event(sq == null || near(sq.getX(), sq.getY(), cars()));
    }
}

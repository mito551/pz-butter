package pzbutter;

import java.util.HashMap;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/** vehicleAskOnce: while a client's chunk does not list a vehicle, the vehicle asks the server for its position every tick. The same question is asked again only after a third of a second. The passenger requests are {@link VehicleParkedSync}'s. */
@On(Threads.Kind.ANY)
public final class VehicleAskOnce {
    private VehicleAskOnce() {}

    public static final Guard guard = new Guard("vehicleAskOnce");

    @Guarded("guard")
    static void init() { guard.arm(); WorldExit.join("vehicleAskOnce", VehicleAskOnce::reset).holds(asked::size); }

    static final short POSITION = 2;
    static final long AGAIN_MS = 350;
    private static final HashMap<Short, Long> asked = new HashMap<>();   // vehicle id -> last question; at most one entry per id
    private static final LongAdder WORK = Work.counter("vehicleAskOnce");

    static synchronized boolean ask(short id, short flag, long nowMs) {
        if (flag != POSITION) return true;
        Long last = asked.get(id);
        if (last != null && nowMs - last >= 0 && nowMs - last < AGAIN_MS) return false;
        asked.put(id, nowMs);
        return true;
    }

    static synchronized void reset() { asked.clear(); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(short id, short flag) {
        if (ask(id, flag, System.nanoTime() / 1_000_000)) return false;
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.vehicles.VehicleManager", methodName = "sendVehicleRequest", strictMatch = true)
    @Uses({"vehicleAskOnce"})
    public static class Send {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) short id, @Patch.Argument(1) short flag) { return skip(id, flag); }
    }
}

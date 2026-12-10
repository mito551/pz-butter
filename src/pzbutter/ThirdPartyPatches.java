package pzbutter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;

/**
 * Plan 17: while one of KI5's per-frame handlers runs, let at most one
 * part-mod-data send per vehicle part through per 100 ms. A suppressed call
 * is remembered and sent once the handler window closes, so the last state
 * is not lost. All other callers go straight to the game.
 */
@Uses({Targets.KI5_COMPAT})
@On(Threads.Kind.ANY)
public final class ThirdPartyPatches {
    static final Guard guard = new Guard("PZButter_KI5 part-mod throttle");
    static final long WINDOW_MS = 100;
    static volatile int everyDepth;

    private static final Map<Long, Long> allowed = new LinkedHashMap<>();
    private static final Map<Long, Pending> pending = new LinkedHashMap<>();
    // Test seam: endEvery() calls this once per suppressed (vehicle, part).
    static BiConsumer<BaseVehicle, VehiclePart> sender = (v, p) -> v.transmitPartModData(p);

    private ThirdPartyPatches() {}

    /** The mod list or a switch may have changed (ResetLua): drop the vehicle references and the held state. */
    @Guarded("guard")
    static void clearForReload() {
        everyDepth = 0;
        allowed.clear();
        pending.clear();
    }

    public static void beginEvery() {
        int d = everyDepth;
        everyDepth = d < 1000 ? d + 1 : d;
    }

    public static void endEvery() {
        int d = everyDepth;
        if (d > 0) everyDepth = d - 1;
        if (everyDepth == 0) flush();
    }

    /** True when the call may go through; false when it is suppressed for this window. */
    @Guarded(value = "guard", orElse = "true")
    public static boolean partModGate(long vehicleId, int part, long nowMs) {
        if (everyDepth <= 0 || !Targets.ki5) return true;
        long key = key(vehicleId, part);
        Long at = allowed.get(key);
        if (at == null || nowMs - at >= WINDOW_MS || nowMs < at) {
            allowed.put(key, nowMs);
            return true;
        }
        return false;
    }

    /** Remember a suppressed call so the last state can be sent when the window closes. */
    @Guarded("guard")
    public static void notePart(long vehicleId, int part, BaseVehicle v, VehiclePart p) {
        pending.put(key(vehicleId, part), new Pending(v, p));
    }

    static void flush() {
        if (pending.isEmpty()) return;
        Map<Long, Pending> copy = new LinkedHashMap<>(pending);
        pending.clear();
        for (Pending p : copy.values()) {
            try {
                if (p.v != null && p.part != null) sender.accept(p.v, p.part);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    static long key(long vehicleId, int part) {
        return (vehicleId << 32) ^ (part & 0xffffffffL);
    }

    static int pendingForTest() {
        return pending.size();
    }

    static int allowedForTest() {
        return allowed.size();
    }

    static void resetForTest() {
        everyDepth = 0;
        allowed.clear();
        pending.clear();
        sender = (v, p) -> v.transmitPartModData(p);
    }

    private static final class Pending {
        final BaseVehicle v;
        final VehiclePart part;

        Pending(BaseVehicle v, VehiclePart part) {
            this.v = v;
            this.part = part;
        }
    }

    @Guarded(value = "guard", orElse = "false")
    public static boolean onPartModData(BaseVehicle self, VehiclePart part) {
        if (self == null || part == null) return false;
        long id = self.getId();
        int index = part.getIndex();
        if (partModGate(id, index, System.currentTimeMillis())) return false;
        notePart(id, index, self, part);
        return true;
    }

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "transmitPartModData")
    public static class PartModData {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This BaseVehicle self, @Patch.Argument(0) VehiclePart part) {
            return onPartModData(self, part);
        }
    }
}

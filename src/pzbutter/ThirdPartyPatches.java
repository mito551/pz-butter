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

    private static final long EMPTY = Long.MIN_VALUE;
    private static long[] aKey = new long[64], aVal = new long[64];
    private static int aSize;
    private static long[] pKey = new long[32];
    private static BaseVehicle[] pVeh = new BaseVehicle[32];
    private static VehiclePart[] pPart = new VehiclePart[32];
    private static int pSize;
    static { java.util.Arrays.fill(aKey, EMPTY); java.util.Arrays.fill(pKey, EMPTY); }

    // Test seam: endEvery() calls this once per suppressed (vehicle, part).
    static BiConsumer<BaseVehicle, VehiclePart> sender = (v, p) -> v.transmitPartModData(p);

    private ThirdPartyPatches() {}

    private static int mix(long k) {
        k ^= (k >>> 33);
        k *= 0xff51afd7ed558ccdL;
        return (int) (k ^ (k >>> 33));
    }

    private static void growAllowed() {
        int n = aKey.length << 1, mask = n - 1;
        long[] nk = new long[n], nv = new long[n];
        java.util.Arrays.fill(nk, EMPTY);
        for (int i = 0; i < aKey.length; i++) {
            long k = aKey[i];
            if (k == EMPTY) continue;
            int s = mix(k) & mask;
            while (nk[s] != EMPTY) s = (s + 1) & mask;
            nk[s] = k; nv[s] = aVal[i];
        }
        aKey = nk; aVal = nv;
    }

    private static void growPending() {
        int n = pKey.length << 1, mask = n - 1;
        long[] nk = new long[n];
        BaseVehicle[] nv = new BaseVehicle[n];
        VehiclePart[] np = new VehiclePart[n];
        java.util.Arrays.fill(nk, EMPTY);
        for (int i = 0; i < pKey.length; i++) {
            long k = pKey[i];
            if (k == EMPTY) continue;
            int s = mix(k) & mask;
            while (nk[s] != EMPTY) s = (s + 1) & mask;
            nk[s] = k; nv[s] = pVeh[i]; np[s] = pPart[i];
        }
        pKey = nk; pVeh = nv; pPart = np;
    }

    /** The mod list or a switch may have changed (ResetLua): drop the vehicle references and the held state. */
    @Guarded("guard")
    static void clearForReload() {
        everyDepth = 0;
        java.util.Arrays.fill(aKey, EMPTY); aSize = 0;
        java.util.Arrays.fill(pKey, EMPTY); java.util.Arrays.fill(pVeh, null); java.util.Arrays.fill(pPart, null); pSize = 0;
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
        if (key == EMPTY) key = EMPTY + 1;
        long[] ks = aKey;
        int mask = ks.length - 1, s = mix(key) & mask;
        while (true) {
            long k = ks[s];
            if (k == key) {
                long at = aVal[s];
                if (nowMs - at >= WINDOW_MS || nowMs < at) {
                    aVal[s] = nowMs;
                    return true;
                }
                return false;
            }
            if (k == EMPTY) {
                if ((aSize + 1) * 3 >= ks.length * 2) {
                    growAllowed();
                    ks = aKey; mask = ks.length - 1; s = mix(key) & mask;
                    while (ks[s] != EMPTY) s = (s + 1) & mask;
                }
                ks[s] = key;
                aVal[s] = nowMs;
                aSize++;
                return true;
            }
            s = (s + 1) & mask;
        }
    }

    /** Remember a suppressed call so the last state can be sent when the window closes. */
    @Guarded("guard")
    public static void notePart(long vehicleId, int part, BaseVehicle v, VehiclePart p) {
        long key = key(vehicleId, part);
        if (key == EMPTY) key = EMPTY + 1;
        long[] ks = pKey;
        int mask = ks.length - 1, s = mix(key) & mask;
        while (true) {
            long k = ks[s];
            if (k == key) { pVeh[s] = v; pPart[s] = p; return; }
            if (k == EMPTY) {
                if ((pSize + 1) * 3 >= ks.length * 2) {
                    growPending();
                    ks = pKey; mask = ks.length - 1; s = mix(key) & mask;
                    while (ks[s] != EMPTY) s = (s + 1) & mask;
                }
                ks[s] = key; pVeh[s] = v; pPart[s] = p; pSize++;
                return;
            }
            s = (s + 1) & mask;
        }
    }

    static void flush() {
        if (pSize == 0) return;
        int n = pSize;
        BaseVehicle[] vs = new BaseVehicle[n];
        VehiclePart[] ps = new VehiclePart[n];
        int j = 0;
        for (int i = 0; i < pKey.length; i++) {
            if (pKey[i] != EMPTY) {
                vs[j] = pVeh[i]; ps[j++] = pPart[i];
                pKey[i] = EMPTY; pVeh[i] = null; pPart[i] = null;
            }
        }
        pSize = 0;
        for (int i = 0; i < j; i++) {
            try {
                if (vs[i] != null && ps[i] != null) sender.accept(vs[i], ps[i]);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    static long key(long vehicleId, int part) {
        return (vehicleId << 32) ^ (part & 0xffffffffL);
    }

    static int pendingForTest() {
        return pSize;
    }

    static int allowedForTest() {
        return aSize;
    }

    static void resetForTest() {
        clearForReload();
        sender = (v, p) -> v.transmitPartModData(p);
    }

    @Guarded(value = "guard", orElse = "false")
    public static boolean onPartModData(BaseVehicle self, VehiclePart part) {
        if (everyDepth <= 0 || !Targets.ki5 || self == null || part == null) return false;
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

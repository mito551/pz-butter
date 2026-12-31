package pzbutter;

import java.util.HashMap;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.math.PZMath;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.network.GameClient;
import zombie.vehicles.BaseVehicle;

/**
 * remoteVehicleEdgeHold (MP client): when another player's moving vehicle crosses into a chunk that is still streaming
 * in ({@code sq == null}), vanilla's {@code VehicleManager.clientUpdateVehiclePos} immediately removes the vehicle from
 * the world and clears its square, causing it to blink out and reset interpolation. Hold the previous square for up to
 * {@link #HOLD_MS} ms while the target chunk is queued in {@code IsoChunkMap.SharedChunks}; if the chunk still has not
 * arrived after the grace window, fall through to stock removal.
 */
@On(Threads.Kind.ANY)
public final class VehicleEdgeHold {
    private VehicleEdgeHold() {}

    public static final Guard guard = Guard.auto("remoteVehicleEdgeHold");

    static final long HOLD_MS = 500L;
    static final int MAX_TRACKED = 256;
    private static final HashMap<Integer, Long> heldSince = new HashMap<>();
    static { WorldExit.join("remoteVehicleEdgeHold", VehicleEdgeHold::reset).holds(VehicleEdgeHold::trackedForTest); }
    private static final LongAdder WORK = Work.counter("remoteVehicleEdgeHold");

    /** Pure decision: hold {@code id} for up to {@link #HOLD_MS} ms while its target chunk is streaming in. */
    static boolean decide(int id, boolean hasPrevSquare, boolean chunkLoading, long nowMs) {
        synchronized (heldSince) {
            if (!hasPrevSquare || !chunkLoading) {
                heldSince.remove(id);
                return false;
            }
            Long since = heldSince.get(id);
            if (since == null) {
                if (heldSince.size() >= MAX_TRACKED) return false;
                heldSince.put(id, nowMs);
                return true;
            }
            long elapsed = nowMs - since;
            if (elapsed >= 0L && elapsed < HOLD_MS) return true;
            heldSince.remove(id);
            return false;
        }
    }

    static void clear(int id) { synchronized (heldSince) { heldSince.remove(id); } }

    static void reset() { synchronized (heldSince) { heldSince.clear(); } }

    static int trackedForTest() { synchronized (heldSince) { return heldSince.size(); } }

    private static boolean isChunkStreaming(int wx, int wy) {
        var shared = IsoChunkMap.SharedChunks;
        if (shared == null) return false;
        IsoChunk ch = shared.get((wx << 16) + wy);
        return ch != null && !ch.loaded;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean onClientUpdatePos(Object vehObj, float x, float y, float z, Object sqObj) {
        if (!(vehObj instanceof BaseVehicle v)) return false;
        if (sqObj != null) {
            clear(v.vehicleId);
            return false;
        }
        if (!GameClient.client) return false;
        if (v.isNetPlayerAuthorization(BaseVehicle.Authorization.Local)
                || v.isNetPlayerAuthorization(BaseVehicle.Authorization.LocalCollide)) return false;
        IsoChunk prevChunk = v.square != null ? v.square.chunk : null;
        boolean hasPrev = v.addedToWorld && prevChunk != null && prevChunk.loaded
                && prevChunk.refs != null && !prevChunk.refs.isEmpty();
        int wx = PZMath.fastfloor(x) >> 3;
        int wy = PZMath.fastfloor(y) >> 3;
        if (!decide(v.vehicleId, hasPrev, isChunkStreaming(wx, wy), System.nanoTime() / 1_000_000L)) return false;
        v.setX(x);
        v.setY(y);
        v.setZ(0.0f);
        v.polyDirty = true;
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.vehicles.VehicleManager", methodName = "clientUpdateVehiclePos", strictMatch = true)
    @Uses({"remoteVehicleEdgeHold"})
    public static class ClientPos {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object vehicle, @Patch.Argument(1) float x,
                                    @Patch.Argument(2) float y, @Patch.Argument(3) float z,
                                    @Patch.Argument(4) Object sq) {
            return onClientUpdatePos(vehicle, x, y, z, sq);
        }
    }
}

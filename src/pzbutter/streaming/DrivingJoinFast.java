package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/**
 * drivingJoinFast: eliminates redundant per-chunk-join overhead while driving outdoors at >30 km/h:
 * 1) Throttles IsoPlayer.dirtyRecalcGridStackTime resets in IsoChunkMap.updateInternal to at most once every 500 ms.
 * 2) Coalesces PolygonalMap2.addChunkToWorld PMThread.wake() calls to at most once per frame while driving.
 */
public final class DrivingJoinFast {
    private DrivingJoinFast() {}

    static final String CHUNK_MAP = "zombie/iso/IsoChunkMap";
    static final String POLY_MAP = "zombie/pathfind/PolygonalMap2";
    static final Guard guard = new Guard("drivingJoinFast");

    static final long RECALC_COOLDOWN_NS = 500_000_000L;
    static final float FAST_DRIVE_KMH = 30.0f;

    private static long lastRecalcNs;
    private static long lastWakeFrame = -1L;
    private static volatile Object pendingPmThread;

    static long recalcSkipped, wakesCoalesced;

    static void init() {
        guard.arm();
        lastRecalcNs = 0L;
        lastWakeFrame = -1L;
        pendingPmThread = null;
    }

    /** Pure decision: true if an outdoor fast-driving recalc reset should be skipped within cooldown. */
    static boolean shouldSkipRecalc(boolean fastDrivingOutdoor, long nowNs, long prevNs) {
        return fastDrivingOutdoor && prevNs != 0L && nowNs - prevNs < RECALC_COOLDOWN_NS;
    }

    static boolean isDrivingOutdoorsFast(zombie.characters.IsoPlayer p) {
        if (p == null) return false;
        zombie.vehicles.BaseVehicle v = p.getVehicle();
        if (v == null) return false;
        if (Math.abs(v.getCurrentSpeedKmHour()) < FAST_DRIVE_KMH) return false;
        var sq = p.getCurrentSquare();
        return sq == null || sq.getRoom() == null;
    }

    static boolean anyPlayerDrivingFast() {
        zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
        int n = zombie.characters.IsoPlayer.numPlayers;
        for (int i = 0; ps != null && i < n && i < ps.length; i++) {
            if (isDrivingOutdoorsFast(ps[i])) return true;
        }
        return false;
    }

    /** Replaces `player.dirtyRecalcGridStackTime = 20.0f` in IsoChunkMap.updateInternal. */
    public static void setDirtyRecalc(zombie.characters.IsoPlayer player, float value) {
        if (player == null) return;
        if (guard.on) {
            try {
                long now = System.nanoTime();
                if (shouldSkipRecalc(isDrivingOutdoorsFast(player), now, lastRecalcNs)) {
                    recalcSkipped++;
                    return;
                }
                lastRecalcNs = now;
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
        player.dirtyRecalcGridStackTime = value;
    }

    /** Replaces `this.thread.wake()` inside PolygonalMap2.addChunkToWorld. */
    public static void wakePathfind(Object pmThread) {
        if (pmThread == null) return;
        if (guard.on) {
            try {
                long fn = FrameClock.frameNo;
                if (fn == lastWakeFrame && anyPlayerDrivingFast()) {
                    pendingPmThread = pmThread;
                    wakesCoalesced++;
                    return;
                }
                lastWakeFrame = fn;
                pendingPmThread = null;
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
        invokeWake(pmThread);
    }

    /** Called at FrameClock.end() so any coalesced pathfinder wake fires cleanly once at end of frame. */
    static void flushPendingWake() {
        Object t = pendingPmThread;
        if (t != null) {
            pendingPmThread = null;
            invokeWake(t);
        }
    }

    private static volatile java.lang.invoke.MethodHandle wakeMh;

    private static void invokeWake(Object pmThread) {
        try {
            var mh = wakeMh;
            if (mh == null) {
                mh = Game.method(pmThread.getClass(), "wake", java.lang.invoke.MethodType.methodType(void.class));
                wakeMh = mh;
            }
            if (mh != null) mh.invoke(pmThread);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    // ---- bytecode rewrites (body-only, addsFields = false) ----

    static byte[] rewriteChunkMap(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, CHUNK_MAP, "updateInternal()V", Edit.at(1, Edit.field(Opcode.PUTFIELD, "zombie/characters/IsoPlayer", "dirtyRecalcGridStackTime"),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.DrivingJoinFast"), "setDirtyRecalc", MethodTypeDesc.ofDescriptor("(Lzombie/characters/IsoPlayer;F)V"))));
    }

    static byte[] rewritePolyMap(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, POLY_MAP, "addChunkToWorld(Lzombie/iso/IsoChunk;)V", Edit.at(1, Edit.call("zombie/pathfind/PolygonalMap2$PMThread", "wake", "()V"),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.DrivingJoinFast"), "wakePathfind", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)V"))));
    }
}

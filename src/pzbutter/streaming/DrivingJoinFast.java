package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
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
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNK_MAP)) return pzbutter.Miss.because("DrivingJoinFast.rewriteChunkMap: !m.thisClass().asInternalName().equals(CHUNK_MAP)");
        if (Rewrites.method(m, "updateInternal", "()V") == null) return pzbutter.Miss.because("DrivingJoinFast.rewriteChunkMap: Rewrites.method(m, \"updateInternal\", \"()V\") == null");
        ClassDesc djf = ClassDesc.of("pzbutter.DrivingJoinFast");
        ClassDesc player = ClassDesc.of("zombie.characters.IsoPlayer");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD
                    && f.owner().asInternalName().equals("zombie/characters/IsoPlayer")
                    && f.name().equalsString("dirtyRecalcGridStackTime") && f.type().equalsString("F")) {
                hits[0]++;
                cb.invokestatic(djf, "setDirtyRecalc", MethodTypeDesc.of(ConstantDescs.CD_void, player, ConstantDescs.CD_float));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("updateInternal") && mm.methodType().equalsString("()V"), ct));
        return hits[0] == 1 ? out : null;
    }

    static byte[] rewritePolyMap(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(POLY_MAP)) return pzbutter.Miss.because("DrivingJoinFast.rewritePolyMap: !m.thisClass().asInternalName().equals(POLY_MAP)");
        if (Rewrites.method(m, "addChunkToWorld", "(Lzombie/iso/IsoChunk;)V") == null) return pzbutter.Miss.because("DrivingJoinFast.rewritePolyMap: Rewrites.method(m, \"addChunkToWorld\", \"(Lzombie/iso/IsoChunk;)V\") == null");
        ClassDesc djf = ClassDesc.of("pzbutter.DrivingJoinFast");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL
                    && i.owner().asInternalName().equals("zombie/pathfind/PolygonalMap2$PMThread")
                    && i.name().equalsString("wake") && i.type().equalsString("()V")) {
                hits[0]++;
                cb.invokestatic(djf, "wakePathfind", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("addChunkToWorld") && mm.methodType().equalsString("(Lzombie/iso/IsoChunk;)V"), ct));
        return hits[0] == 1 ? out : null;
    }
}

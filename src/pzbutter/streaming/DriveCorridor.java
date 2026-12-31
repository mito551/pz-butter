package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.LongAdder;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.iso.IsoChunkMap;
import zombie.iso.Vector2;
import zombie.vehicles.BaseVehicle;

/**
 * driveCorridorLead: replaces vanilla's player-facing driving look-ahead in {@code IsoChunkMap.ProcessChunkPos} and the
 * fixed 10-tile look-ahead in {@code WorldStreamer$ChunkComparator.init} with velocity-vector corridor prediction:
 * <ul>
 *   <li>Uses the vehicle's actual horizontal velocity ({@code jniLinearVelocity.x/z}), falling back to vehicle forward
 *       at low speed, so Viewpoint freelook, drifting, reversing, and split-screen passengers never shift the chunk map
 *       off the road ahead.</li>
 *   <li>Clamps the chunk-map lead to {@code max(0, (chunkGridWidth / 2 - 2) * 8)} tiles so at least two chunks always
 *       remain loaded behind a fast car (preventing self-unloading trailing chunks from freezing Bullet physics).</li>
 *   <li>Alternates X and Y shifts on diagonal movement instead of starving Y until X finishes.</li>
 *   <li>Extends {@code WorldStreamer$ChunkComparator} look-ahead along vehicle velocity up to half the chunk grid.</li>
 * </ul>
 */
@On(Threads.Kind.ANY)
public final class DriveCorridor {
    private DriveCorridor() {}

    public static final Guard guard = Guard.auto("driveCorridorLead");

    static final String CHUNKMAP = "zombie/iso/IsoChunkMap";
    static final String COMPARATOR = "zombie/iso/WorldStreamer$ChunkComparator";

    static final float MIN_VEL_KMH = 3.0f;
    static final float MIN_COMP_KMH = 15.0f;
    static final float MAP_LEAD_SEC = 1.1f;
    static final float COMP_LEAD_SEC = 1.8f;
    static final float COMP_MIN_TILES = 10.0f;

    private static final boolean[] preferY = new boolean[4];
    private static final Vector3f tmpFwd = new Vector3f();   // main thread only (ProcessChunkPos)
    private static final LongAdder WORK = Work.counter("driveCorridorLead");

    static { WorldExit.join("driveCorridorLead", DriveCorridor::reset); }

    static void reset() {
        for (int i = 0; i < preferY.length; i++) preferY[i] = false;
    }

    static long pack(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    static int unpackX(long p) { return (int) (p >>> 32); }

    static int unpackY(long p) { return (int) p; }

    private static int floorDiv8(float v) {
        int f = (int) Math.floor(v / 8.0f);
        return f;
    }

    /**
     * Pure target-chunk calculation for a player inside a vehicle.
     *
     * @param preferYOut length-1 array (nullable in tests) updated with the next diagonal alternation preference.
     * @return packed {@code (targetChunkX, targetChunkY)} for {@code IsoChunkMap.ProcessChunkPos}.
     */
    static long targetChunk(float px, float py, float vx, float vy, float fwdX, float fwdY,
                            float speedKmh, int worldX, int worldY, int gridWidth,
                            int followShiftTiles, boolean preferYNow, boolean[] preferYOut) {
        float absKmh = Math.abs(speedKmh);
        float dirX, dirY;
        float v2 = vx * vx + vy * vy;
        if (absKmh >= MIN_VEL_KMH && v2 > 0.01f) {
            float inv = 1.0f / (float) Math.sqrt(v2);
            dirX = vx * inv;
            dirY = vy * inv;
        } else {
            float f2 = fwdX * fwdX + fwdY * fwdY;
            if (f2 > 1e-6f) {
                float inv = 1.0f / (float) Math.sqrt(f2);
                dirX = fwdX * inv;
                dirY = fwdY * inv;
            } else {
                dirX = 0.0f;
                dirY = 0.0f;
            }
        }
        float maxSafeLead = Math.max(0.0f, (gridWidth / 2 - 2) * 8.0f);
        float lead = Math.min(maxSafeLead, (absKmh / 3.6f) * MAP_LEAD_SEC);
        int cx = floorDiv8(px + dirX * lead - followShiftTiles);
        int cy = floorDiv8(py + dirY * lead - followShiftTiles);

        // Enforce strict safety invariant: never shift more than maxSafeChunks from the car's own chunk
        // unless followShiftTiles itself moved it (non-driving floor offset).
        int carCx = floorDiv8(px - followShiftTiles);
        int carCy = floorDiv8(py - followShiftTiles);
        int maxChunkDelta = Math.max(0, gridWidth / 2 - 2);
        cx = Math.max(carCx - maxChunkDelta, Math.min(carCx + maxChunkDelta, cx));
        cy = Math.max(carCy - maxChunkDelta, Math.min(carCy + maxChunkDelta, cy));

        int dx = cx - worldX;
        int dy = cy - worldY;
        boolean nextPreferY = preferYNow;
        if (dx != 0 && dy != 0 && Math.abs(dx) < gridWidth && Math.abs(dy) < gridWidth) {
            if (preferYNow) {
                // Suppress X for this frame so vanilla's `if (x != worldX) ... else if (y != worldY)` shifts Y.
                cx = worldX;
                nextPreferY = false;
            } else {
                nextPreferY = true;
            }
        }
        if (preferYOut != null && preferYOut.length > 0) preferYOut[0] = nextPreferY;
        return pack(cx, cy);
    }

    /** Pure comparator look-ahead anchor for a moving vehicle. Returns true if {@code out[0..1]} was updated. */
    static boolean comparatorLead(float px, float py, float vx, float vy, float speedKmh, int gridWidth, float[] out) {
        float absKmh = Math.abs(speedKmh);
        if (absKmh < MIN_COMP_KMH) return false;
        float v2 = vx * vx + vy * vy;
        if (!(v2 > 0.25f)) return false;
        float inv = 1.0f / (float) Math.sqrt(v2);
        float maxLead = Math.max(COMP_MIN_TILES, (gridWidth / 2) * 8.0f);
        float lead = Math.max(COMP_MIN_TILES, Math.min(maxLead, (absKmh / 3.6f) * COMP_LEAD_SEC));
        out[0] = px + vx * inv * lead;
        out[1] = py + vy * inv * lead;
        return true;
    }

    /** Called from rewritten IsoChunkMap.ProcessChunkPos right after (x, y) chunk coords are computed. */
    public static long adjustTarget(IsoChunkMap map, IsoGameCharacter chr, int vanillaX, int vanillaY) {
        if (!guard.on || map == null || !(chr instanceof IsoPlayer p)) return pack(vanillaX, vanillaY);
        try {
            BaseVehicle v = p.getVehicle();
            if (v == null) return pack(vanillaX, vanillaY);
            int pid = map.playerId;
            boolean pref = pid >= 0 && pid < preferY.length && preferY[pid];
            boolean[] nextPref = {pref};
            v.getForwardVector(tmpFwd);
            Vector3f vel = v.jniLinearVelocity;
            float vx = vel != null ? vel.x : 0.0f;
            float vz = vel != null ? vel.z : 0.0f;
            int followShift = Settings.flag("chunkGridFollowView")
                    ? StreamFast.followShift(PZMath.fastfloor(p.getZ())) : 0;
            long packed = targetChunk(
                    p.getX(), p.getY(),
                    vx, vz,
                    tmpFwd.x, tmpFwd.z,
                    v.getCurrentSpeedKmHour(),
                    map.worldX, map.worldY, IsoChunkMap.chunkGridWidth,
                    followShift, pref, nextPref);
            if (pid >= 0 && pid < preferY.length) preferY[pid] = nextPref[0];
            WORK.increment();
            return packed;
        } catch (Throwable t) {
            guard.fail(t);
            return pack(vanillaX, vanillaY);
        }
    }

    /** Called before return from rewritten WorldStreamer$ChunkComparator.init (streamer thread). */
    public static void comparatorFill(Vector2[] pos) {
        if (!guard.on || pos == null) return;
        try {
            IsoPlayer[] players = IsoPlayer.players;
            if (players == null) return;
            int gw = IsoChunkMap.chunkGridWidth;
            float[] out = new float[2];
            int n = Math.min(pos.length, players.length);
            for (int i = 0; i < n; i++) {
                IsoPlayer p = players[i];
                Vector2 slot = pos[i];
                if (p == null || slot == null) continue;
                BaseVehicle v = p.getVehicle();
                if (v == null || v.jniLinearVelocity == null) continue;
                if (comparatorLead(p.getX(), p.getY(), v.jniLinearVelocity.x, v.jniLinearVelocity.z,
                        v.getCurrentSpeedKmHour(), gw, out)) {
                    slot.x = out[0];
                    slot.y = out[1];
                }
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /**
     * Rewrites {@code IsoChunkMap.ProcessChunkPos(IsoGameCharacter)} to pass the computed target chunk {@code (x, y)}
     * through {@link #adjustTarget} right after {@code istore 5} (the second {@code PZMath.fastfloor} store). Composes
     * cleanly with {@link StreamRewrites#followView} in either order and uses zero extra local slots.
     */
    static byte[] rewriteChunkMap(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CHUNKMAP);
        if (m == null) return Miss.because("DriveCorridor.rewriteChunkMap: m == null");
        ClassDesc me = ClassDesc.of("pzbutter.DriveCorridor");
        ClassDesc cm = ClassDesc.of("zombie.iso.IsoChunkMap");
        ClassDesc chr = ClassDesc.of("zombie.characters.IsoGameCharacter");
        MethodTypeDesc desc = MethodTypeDesc.of(ConstantDescs.CD_long, cm, chr, ConstantDescs.CD_int, ConstantDescs.CD_int);
        int[] seen = {0};
        CodeTransform ct = new CodeTransform() {
            boolean afterFastFloor;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                cb.with(e);
                if (e instanceof InvokeInstruction inv
                        && inv.owner().asInternalName().equals("zombie/core/math/PZMath")
                        && inv.name().equalsString("fastfloor")) {
                    afterFastFloor = true;
                    return;
                }
                if (afterFastFloor && e instanceof StoreInstruction st
                        && st.opcode() == Opcode.ISTORE && st.slot() == 5 && st.typeKind() == TypeKind.INT) {
                    seen[0]++;
                    afterFastFloor = false;
                    cb.aload(0).aload(1).iload(4).iload(5)
                      .invokestatic(me, "adjustTarget", desc)
                      .dup2().bipush(32).lushr().l2i().istore(4)
                      .l2i().istore(5);
                    return;
                }
                if (!(e instanceof java.lang.classfile.PseudoInstruction)) afterFastFloor = false;
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m,
                java.lang.classfile.ClassTransform.transformingMethodBodies(
                        x -> x.methodName().equalsString("ProcessChunkPos")
                                && x.methodType().equalsString("(Lzombie/characters/IsoGameCharacter;)V"), ct));
        return seen[0] == 1 ? out : Miss.because("DriveCorridor.rewriteChunkMap: seen=" + seen[0]);
    }

    /** Rewrites {@code WorldStreamer$ChunkComparator.init()} to call {@link #comparatorFill} right before return. */
    static byte[] rewriteComparator(byte[] classFile, ClassLoader loader) {
        ClassDesc vec = ClassDesc.of("zombie.iso.Vector2").arrayType();
        return Edit.in(classFile, loader, COMPARATOR, "init()V",
                Edit.at(1, new Edit.Spot("return", e -> e instanceof ReturnInstruction),
                        (cb, e, _) -> cb.aload(0)
                                .getfield(ClassDesc.of("zombie.iso.WorldStreamer$ChunkComparator"), "pos", vec)
                                .invokestatic(ClassDesc.of("pzbutter.DriveCorridor"), "comparatorFill",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, vec))
                                .with(e)));
    }
}

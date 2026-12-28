package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;

/**
 * kinematicCoast (0.1% tier): guaranteed collision-free kinematic dead-reckoning for distant open-space zombies.
 * For calm zombies >12 tiles from any player (not attacking, crawling, burning, grappling, or climbing) moving
 * smoothly in open terrain, computes velocity (vx, vy) and a safe coast horizon K in [4..20] frames, advancing
 * (x, y) linearly at 60 FPS while skipping full state-machine / ActionContext / separate / Lua work for K frames.
 */
public final class KinematicCoast {
    private KinematicCoast() {}

    static final String ISO_ZOMBIE = "zombie/characters/IsoZombie";
    static final Guard guard = new Guard("kinematicCoast");

    static final float MIN_PLAYER_DIST_SQ = 12.0f * 12.0f;
    static final int MIN_HORIZON = 4;
    static final int MAX_HORIZON = 20;
    static final float MAX_STEP_PER_FRAME = 0.25f;
    private static final float MAX_STEP_SQ = MAX_STEP_PER_FRAME * MAX_STEP_PER_FRAME;

    static final class State {
        float lastX, lastY;
        float vx, vy;
        int remain;
        long lastFrame;
    }

    // Lock-free ConcurrentHashMap (IsoZombie uses identity hash/equals): eliminates global synchronized(WeakHashMap) lock contention across entity workers and expungeStaleEntries() on every zombie update.
    private static final ConcurrentHashMap<Object, State> STATES = new ConcurrentHashMap<>(512);
    static long coastedFrames, fullFrames;
    static { WorldExit.join("kinematicCoast", STATES::clear).holds(STATES::size); }

    static void init() {
        guard.arm();
        STATES.clear();
        coastedFrames = 0L;
        fullFrames = 0L;
    }

    /**
     * Pure horizon computation: given open radius in tiles and step speed in tiles/frame, returns guaranteed
     * collision-free coast frames clamped to [0, MAX_HORIZON] (0 means do not coast).
     */
    static int computeHorizon(float safeRadiusTiles, float stepTilesPerFrame, float playerDistSq) {
        if (playerDistSq <= MIN_PLAYER_DIST_SQ) return 0;
        if (safeRadiusTiles < 1.0f) return 0;
        if (stepTilesPerFrame > MAX_STEP_PER_FRAME) return 0;
        if (stepTilesPerFrame < 1e-4f) return MAX_HORIZON;   // stationary distant zombie can safely coast
        int k = (int) Math.floor(safeRadiusTiles / stepTilesPerFrame);
        if (k < MIN_HORIZON) return 0;
        return Math.min(MAX_HORIZON, k);
    }

    private static float nearestPlayerDistSq(float zx, float zy) {
        zombie.characters.IsoPlayer[] ps = zombie.characters.IsoPlayer.players;
        int n = zombie.characters.IsoPlayer.numPlayers;
        float best = Float.MAX_VALUE;
        for (int i = 0; ps != null && i < n && i < ps.length; i++) {
            zombie.characters.IsoPlayer p = ps[i];
            if (p == null) continue;
            float dx = zx - p.getX(), dy = zy - p.getY();
            float d2 = dx * dx + dy * dy;
            if (d2 < best) best = d2;
        }
        return best;
    }

    private static boolean isEligibleZombie(zombie.characters.IsoZombie z) {
        if (z.isDead() || z.isAttacking() || z.isCrawling() || z.isOnFire() || z.isFakeDead() || z.isFalling()) return false;
        if (z.target != null || z.isKnockedDown() || z.hasHitReaction() || LimbsCoord.owns(z)) return false;
        var sq = z.getCurrentSquare();
        if (sq == null || sq.getRoom() != null) return false;   // outdoor open space only
        int ix = sq.x, iy = sq.y, iz = sq.z;
        // Fast path: interior of an 8x8 chunk checks all 8 neighbors directly from chunk.squares[level] without 8 cell.getGridSquare lookups.
        var chunk = sq.chunk;
        int lx = ix & 7, ly = iy & 7;
        if (chunk != null && lx >= 1 && lx <= 6 && ly >= 1 && ly <= 6 && iz >= chunk.minLevel && iz <= chunk.maxLevel) {
            var level = chunk.getSquaresForLevel(iz);
            if (level != null) {
                int c = (ly << 3) | lx;
                return isFreeSq(level[c - 9]) && isFreeSq(level[c - 8]) && isFreeSq(level[c - 7])
                    && isFreeSq(level[c - 1]) && isFreeSq(level[c + 1])
                    && isFreeSq(level[c + 7]) && isFreeSq(level[c + 8]) && isFreeSq(level[c + 9]);
            }
        }
        var cell = zombie.iso.IsoWorld.instance != null ? zombie.iso.IsoWorld.instance.currentCell : null;
        if (cell == null) return false;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oy = -1; oy <= 1; oy++) {
                if (ox == 0 && oy == 0) continue;
                var nsq = cell.getGridSquare(ix + ox, iy + oy, iz);
                if (nsq == null || !nsq.isFree(false)) return false;
            }
        }
        return true;
    }

    private static boolean isFreeSq(zombie.iso.IsoGridSquare nsq) {
        return nsq != null && nsq.isFree(false);
    }

    /** Hook at IsoZombie.update() entry: returns true if smoothly coasted this frame (skip full stock update). */
    public static boolean tryCoast(zombie.characters.IsoZombie z) {
        if (!guard.on || Side.server() || Side.mpClient() || z == null) return false;
        try {
            if (z.isDead()) {
                STATES.remove(z);
                fullFrames++;
                return false;
            }
            float x = z.getX(), y = z.getY();
            float distSq = nearestPlayerDistSq(x, y);
            State st = STATES.get(z);
            if (distSq <= MIN_PLAYER_DIST_SQ) {
                if (st != null) st.remain = 0;
                fullFrames++;
                return false;
            }
            if (st != null && st.remain > 0) {
                // hit, thrown down or taken over by Real Limbs since the coast began: the full update must see it now
                if (z.isAttacking() || z.isOnFire() || z.target != null || z.isKnockedDown() || z.hasHitReaction() || LimbsCoord.owns(z)) {
                    st.remain = 0;
                    fullFrames++;
                    return false;
                }
                float nx = x + st.vx, ny = y + st.vy;
                z.setX(nx);
                z.setY(ny);
                st.lastX = nx;
                st.lastY = ny;
                st.remain--;
                coastedFrames++;
                return true;
            }
            // Full update frame: observe velocity and arm next coast horizon if open-space calm zombie.
            long fn = FrameClock.frameNo;
            if (st == null) {
                st = new State();
                st.lastX = x; st.lastY = y; st.lastFrame = fn;
                STATES.put(z, st);
                fullFrames++;
                return false;
            }
            long df = fn - st.lastFrame;
            if (df >= 1 && df <= 4 && isEligibleZombie(z)) {
                float inv = 1.0f / df;
                float vx = (x - st.lastX) * inv;
                float vy = (y - st.lastY) * inv;
                float speedSq = vx * vx + vy * vy;
                if (speedSq <= MAX_STEP_SQ) {
                    int k = speedSq < 1e-8f ? MAX_HORIZON : computeHorizon(1.5f, (float) Math.sqrt(speedSq), distSq);
                    if (k > 0) {
                        st.vx = vx;
                        st.vy = vy;
                        st.remain = k;
                    }
                }
            }
            st.lastX = x;
            st.lastY = y;
            st.lastFrame = fn;
            fullFrames++;
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    // ---- bytecode rewrite (body-only, addsFields = false) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISO_ZOMBIE)) return pzbutter.Miss.because("KinematicCoast.rewrite: !m.thisClass().asInternalName().equals(ISO_ZOMBIE)");
        if (Rewrites.method(m, "update", "()V") == null) return pzbutter.Miss.because("KinematicCoast.rewrite: Rewrites.method(m, \"update\", \"()V\") == null");
        ClassDesc kc = ClassDesc.of("pzbutter.KinematicCoast");
        ClassDesc iz = ClassDesc.of("zombie.characters.IsoZombie");
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label full = cb.newLabel();
                cb.aload(0).invokestatic(kc, "tryCoast", MethodTypeDesc.of(ConstantDescs.CD_boolean, iz))
                    .ifeq(full).return_().labelBinding(full);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("update") && mm.methodType().equalsString("()V"), ct));
    }
}

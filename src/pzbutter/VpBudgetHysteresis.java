package pzbutter;

import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

import zombie.characters.IsoPlayer;
import zombie.vehicles.BaseVehicle;

/**
 * P7.3 ({@code vpBudgetHysteresis}): stops Viewpoint's {@code ChunkBudget} from immediately evicting and rebuilding
 * meshes that briefly leave the camera frustum while turning or freelooking during a drive:
 * <ul>
 *   <li>Always protects meshes within {@code 24} tiles of the camera.</li>
 *   <li>Protects meshes in a 120-degree forward driving cone (up to {@code 96} tiles ahead) while moving above
 *       {@value #CONE_MIN_KMH} km/h.</li>
 *   <li>Applies a {@code 2.0 s} continuous out-of-view grace period before queueing other out-of-view meshes for
 *       eviction (bypassed automatically if {@code ChunkBudget.tight} signals the pool stayed over 90 % full last
 *       frame).</li>
 * </ul>
 */
@On(Threads.Kind.MAIN)
public final class VpBudgetHysteresis {
    private VpBudgetHysteresis() {}

    static final String BUDGET = "viewpoint/world/ChunkBudget";
    static final String WALK = VpChunkWalk.CLS;

    static final float NEAR_PROTECT_SQ = 24.0f * 24.0f;
    static final float CONE_MAX_SQ = 96.0f * 96.0f;
    static final float CONE_COS = 0.5f;   // cos(60 deg)
    static final float CONE_MIN_KMH = 15.0f;
    static final long GRACE_NS = 2_000_000_000L;

    public static final Guard guard = Guard.auto("vpBudgetHysteresis");

    private static final class State {
        long firstNs;
        long lastFrame;
        State(long firstNs, long lastFrame) { this.firstNs = firstNs; this.lastFrame = lastFrame; }
    }

    private static final WeakHashMap<Object, State> OUT_SINCE = new WeakHashMap<>();
    static LongSupplier clock = System::nanoTime;

    private static long frameSeq;
    private static long frameNowNs;
    private static boolean poolTight;
    private static boolean drivingCone;
    private static float carX, carY, dirX, dirY;

    static {
        WorldExit.join("vpBudgetHysteresis", VpBudgetHysteresis::clear).holds(OUT_SINCE::size);
    }

    static void clear() {
        OUT_SINCE.clear();
        frameSeq = 0L;
        frameNowNs = 0L;
        poolTight = false;
        drivingCone = false;
    }

    /** Called at entry of {@code ChunkBudget.begin()}. */
    public static void beginFrame(boolean tight) {
        if (!guard.on) return;
        try {
            frameSeq++;
            frameNowNs = clock.getAsLong();
            poolTight = tight;
            drivingCone = false;
            BaseVehicle v = VpDriveAhead.localVehicle();
            if (v != null && v.jniLinearVelocity != null && Math.abs(v.getCurrentSpeedKmHour()) > CONE_MIN_KMH) {
                float vx = v.jniLinearVelocity.x, vz = v.jniLinearVelocity.z;
                float v2 = vx * vx + vz * vz;
                if (v2 > 0.25f) {
                    IsoPlayer p = IsoPlayer.getInstance();
                    if (p != null) {
                        float inv = (float) (1.0 / Math.sqrt(v2));
                        carX = p.getX();
                        carY = p.getY();
                        dirX = vx * inv;
                        dirY = vz * inv;
                        drivingCone = true;
                    }
                }
            }
        } catch (Throwable t) {
            guard.fail(t);
            drivingCone = false;
        }
    }

    /** Pure forward-cone test: true when (cx, cy) lies ahead within 60 degrees and 96 tiles of (px, py) along (nx, nz). */
    static boolean inForwardCone(float cx, float cy, float px, float py, float nx, float nz) {
        float dx = cx - px, dy = cy - py;
        float d2 = dx * dx + dy * dy;
        if (d2 <= 1e-4f || d2 > CONE_MAX_SQ) return false;
        float dot = dx * nx + dy * nz;
        if (dot <= 0f) return false;
        return (dot * dot) >= (CONE_COS * CONE_COS) * d2;
    }

    /** Pure eviction protection rule (24-tile core, forward driving cone, and 2 s continuous out-of-view grace). */
    static boolean protect(Object level, float distSq, float cx, float cy, boolean hasCone,
            float px, float py, float nx, float nz, boolean tight, long frame, long nowNs) {
        if (distSq < NEAR_PROTECT_SQ) return true;
        if (hasCone && inForwardCone(cx, cy, px, py, nx, nz)) return true;
        if (tight) return false;
        if (level == null) return false;
        State s = OUT_SINCE.get(level);
        if (s == null) {
            OUT_SINCE.put(level, new State(nowNs, frame));
            return true;
        }
        if (s.lastFrame < frame - 1L) {
            // Level returned into view in between -> restart grace timer.
            s.firstNs = nowNs;
            s.lastFrame = frame;
            return true;
        }
        s.lastFrame = frame;
        return (nowNs - s.firstNs) < GRACE_NS;
    }

    /** Called before {@code ChunkBudget.outOfView(Level, float)} inside {@code ChunkWalk}. */
    public static boolean shouldProtect(Object level, float distSq, float cx, float cy) {
        if (!guard.on) return false;
        try {
            return protect(level, distSq, cx, cy, drivingCone, carX, carY, dirX, dirY, poolTight, frameSeq, frameNowNs);
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** Rewrites {@code ChunkBudget.begin()} to update per-frame timing and driving cone state. */
    static byte[] rewriteBudget(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.VpBudgetHysteresis");
        ClassDesc cbCls = ClassDesc.ofInternalName(BUDGET);
        return Edit.in(classFile, loader, BUDGET, "begin()V",
            Edit.start(cb -> cb.getstatic(cbCls, "tight", ConstantDescs.CD_boolean)
                .invokestatic(me, "beginFrame", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean))));
    }

    /** Rewrites both {@code ChunkBudget.outOfView} call sites in {@code ChunkWalk} with {@link #shouldProtect}. */
    static byte[] rewriteWalk(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.VpBudgetHysteresis");
        ClassDesc cw = ClassDesc.ofInternalName(WALK);
        MethodTypeDesc protDesc = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object,
            ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float);
        return Edit.in(classFile, loader, WALK, null,
            Edit.at(2, Edit.call(BUDGET, "outOfView", "(Lviewpoint/world/ChunkCache$Level;F)V"), (cb, e, _) -> {
                Label allow = cb.newLabel(), done = cb.newLabel();
                cb.dup2()
                    .aload(0).getfield(cw, "centreX", ConstantDescs.CD_float)
                    .aload(0).getfield(cw, "centreY", ConstantDescs.CD_float)
                    .invokestatic(me, "shouldProtect", protDesc)
                    .ifeq(allow)
                    .pop2()
                    .goto_(done)
                    .labelBinding(allow)
                    .with(e)
                    .labelBinding(done);
            }));
    }

    static void resetForTest() {
        clear();
        clock = System::nanoTime;
        guard.on = false;
    }
}

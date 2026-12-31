package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.WeakHashMap;

/**
 * P5.2 ({@code mpSpeedCheckerSmooth}): replaces the single 1-second instantaneous vehicle speed sample in
 * {@code NetworkCharacterAI$SpeedChecker.set} with a 3-sample (~3 s) sliding-window average when
 * {@code isInVehicle == true}. Single-tick arrival bursts after client or mod hitches no longer trigger false
 * {@code AntiCheatSpeed} rollbacks/kicks, while sustained speeding above {@code ServerOptions.speedLimit} still trips
 * the check and on-foot checks remain stock.
 */
@On(Threads.Kind.ANY)
public final class SpeedCheckerSmooth {
    private SpeedCheckerSmooth() {}

    static final String CLS = "zombie/characters/NetworkCharacterAI$SpeedChecker";
    static final int WINDOW_SAMPLES = 3;
    static final long MAX_GAP_MS = 5000L;

    public static final Guard guard = Guard.auto("mpSpeedCheckerSmooth");

    private static final class Ring {
        final float[] dist = new float[WINDOW_SAMPLES];
        final long[] dt = new long[WINDOW_SAMPLES];
        int head, count;
    }

    // Weak keys ensure disconnected players' SpeedCheckers are GC'd automatically with zero server leak.
    private static final WeakHashMap<Object, Ring> RINGS = new WeakHashMap<>();

    static {
        WorldExit.join("mpSpeedCheckerSmooth", SpeedCheckerSmooth::clearAll).holds(SpeedCheckerSmooth::trackedCount);
    }

    static int trackedCount() {
        synchronized (RINGS) { return RINGS.size(); }
    }

    static void clearAll() {
        synchronized (RINGS) { RINGS.clear(); }
    }

    /** Called right before {@code putfield speed:F} in {@code SpeedChecker.set}. */
    public static float smooth(float rawSpeed, Object checker, boolean isInVehicle, long deltaMs) {
        if (!guard.on || checker == null) return rawSpeed;
        try {
            if (!isInVehicle || deltaMs <= 0L || deltaMs > MAX_GAP_MS || !Float.isFinite(rawSpeed)) {
                clear(checker);
                return rawSpeed;
            }
            float stepDist = rawSpeed * (deltaMs / 1000.0f);
            synchronized (RINGS) {
                Ring r = RINGS.get(checker);
                if (r == null) {
                    r = new Ring();
                    RINGS.put(checker, r);
                }
                r.dist[r.head] = stepDist;
                r.dt[r.head] = deltaMs;
                r.head = (r.head + 1) % WINDOW_SAMPLES;
                if (r.count < WINDOW_SAMPLES) r.count++;
                float sumDist = 0f;
                long sumDt = 0L;
                for (int i = 0; i < r.count; i++) {
                    sumDist += r.dist[i];
                    sumDt += r.dt[i];
                }
                return sumDt <= 0L ? rawSpeed : (sumDist * 1000.0f / (float) sumDt);
            }
        } catch (Throwable t) {
            guard.fail(t);
            return rawSpeed;
        }
    }

    /** Called at entry of {@code SpeedChecker.reset()} and when leaving a vehicle. */
    public static void clear(Object checker) {
        if (checker == null) return;
        synchronized (RINGS) {
            RINGS.remove(checker);
        }
    }

    static int trackedForTest() {
        synchronized (RINGS) { return RINGS.size(); }
    }

    static void clearAllForTest() {
        synchronized (RINGS) { RINGS.clear(); }
    }

    /** Rewrites {@code SpeedChecker.set} (vehicle speed smoothing) and {@code reset} (ring clear). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.SpeedCheckerSmooth");
        MethodTypeDesc smoothDesc = MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_float,
            ConstantDescs.CD_Object, ConstantDescs.CD_boolean, ConstantDescs.CD_long);
        MethodTypeDesc clearDesc = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object);
        byte[] out = Edit.in(classFile, loader, CLS, "set(FFZLzombie/vehicles/BaseVehicle;)V",
            Edit.at(2, Edit.field(Opcode.PUTFIELD, CLS, "speed"), (cb, e, n) -> {
                if (n == 1) cb.aload(0).iload(3).lload(6).invokestatic(me, "smooth", smoothDesc);
                cb.with(e);
            }));
        return Edit.in(out, loader, CLS, "reset()V",
            Edit.start(cb -> cb.aload(0).invokestatic(me, "clear", clearDesc)));
    }

    static void resetForTest() {
        clearAllForTest();
        guard.on = false;
    }
}

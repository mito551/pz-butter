package pzbutter;

/**
 * driveLookSmooth / cameraScreenPixels (Plan 10b Task 2, Plan 33 E9): PlayerCamera.update truncates the look-ahead to whole
 * offscreen pixels (rightClickX = (int) rightClickXf). Its look-ahead steps already follow elapsed time (PZMath.step by an
 * amount proportional to the milliseconds since the last call); its follow of the target offset does not: offX += (tOffX - offX) / 15
 * once per call. driveLookSmooth keeps the fraction and gives that follow its lock-rate speed at every frame rate.
 */
public final class CameraPixels {
    private CameraPixels() {}

    public static final Guard smoothGuard = new Guard("driveLookSmooth");
    public static final Guard pixelGuard = new Guard("cameraScreenPixels");

    static void init() {
        try {
            smoothGuard.on = Settings.enabled && Settings.flag("driveLookSmooth");
            pixelGuard.on = Settings.enabled && Settings.flag("cameraScreenPixels");
        } catch (Throwable t) {
            smoothGuard.fail(t);
            pixelGuard.fail(t);
            smoothGuard.on = false;
            pixelGuard.on = false;
        }
    }

    /** The value written to rightClickX (and Y): fractional when smooth; whole screen pixels zoomed in; else stock truncation. */
    public static float publish(float xf, float zoom, boolean smooth, boolean screenPixels) {
        if (smooth) return xf;
        if (screenPixels && zoom > 0f && zoom < 1f) return Math.round(xf / zoom) * zoom;
        return (float) (int) xf;
    }

    /**
     * The divisor that makes offX += (tOffX - offX) / divisor cover what stock covers per lock-rate frame, in dtNs: the exact
     * continuous form of the per-call lerp, 1 - (14/15)^(dt * lockFps). 15, stock, without a previous call or a lock rate.
     */
    public static float followDivisor(long dtNs, int lockFps) {
        if (dtNs <= 0 || lockFps <= 0) return STOCK_FOLLOW;
        double frames = dtNs * (double) lockFps / 1_000_000_000.0;
        return (float) (1.0 / -Math.expm1(frames * Math.log1p(-1.0 / STOCK_FOLLOW)));
    }

    static final float STOCK_FOLLOW = 15f;
    private static final long[] lastNs = new long[4];
    private static float divisor = STOCK_FOLLOW;   // game thread: set for the X line, read again for the Y line

    /** In place of the first 15.0f of PlayerCamera.update. */
    public static float follow(int player) {
        divisor = STOCK_FOLLOW;
        if (!smoothGuard.on) return divisor;
        try {
            long now = System.nanoTime(), last = lastNs[player & 3];
            lastNs[player & 3] = now;
            divisor = followDivisor(last == 0 ? 0 : now - last, zombie.core.PerformanceSettings.getLockFPS());
        } catch (Throwable t) { smoothGuard.fail(t); }
        return divisor;
    }

    /** In place of the second. */
    public static float followAgain() { return divisor; }

    static void forgetTimes() { java.util.Arrays.fill(lastNs, 0); divisor = STOCK_FOLLOW; }

    static final String CAMERA = "zombie/iso/PlayerCamera";

    /** The first two "ldc 15.0f; fdiv" of update(), before anything else it does with its offsets. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CAMERA)) return null;
        var self = java.lang.constant.ClassDesc.of("pzbutter.CameraPixels");
        int[] seen = {0};
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), (cb, e) -> {
                if (seen[0] < 2 && e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Float v && v == STOCK_FOLLOW) {
                    if (seen[0]++ == 0) cb.aload(0).getfield(java.lang.constant.ClassDesc.ofInternalName(CAMERA), "playerIndex", java.lang.constant.ConstantDescs.CD_int)
                        .invokestatic(self, "follow", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_float, java.lang.constant.ConstantDescs.CD_int));
                    else cb.invokestatic(self, "followAgain", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_float));
                } else cb.with(e);
            }));
        if (seen[0] != 2) return null;
        smoothGuard.arm();   // the rewrite runs only when the key is on
        return out;
    }
}

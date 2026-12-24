package pzbutter;

import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * driveLookSmooth / cameraScreenPixels (Plan 10b Task 2, Plan 33 E9): PlayerCamera.update truncates the look-ahead to whole
 * offscreen pixels (rightClickX = (int) rightClickXf). Its look-ahead steps already follow elapsed time (PZMath.step by an
 * amount proportional to the milliseconds since the last call); its follow of the target offset does not: offX += (tOffX - offX) / 15
 * once per call. driveLookSmooth keeps the fraction (also for XToIso / YToIso, which read the offset getOffX truncates) and
 * gives that follow its lock-rate speed at every frame rate, measured between the times the frames are expected on screen: the
 * frame's start plus the learned time from a frame's start to the end of the swap that showed it.
 */
public final class CameraPixels {
    private CameraPixels() {}

    public static final Guard smoothGuard = new Guard("driveLookSmooth");
    public static final Guard pixelGuard = new Guard("cameraScreenPixels");

    static void init() {
        try {
            smoothGuard.on = Settings.enabled && Settings.flag("driveLookSmooth");
            pixelGuard.on = Settings.enabled && Settings.flag("cameraScreenPixels");
            if (smoothGuard.on) { FrameStamps.guard.on = true; PresentLog.guard.on = true; }   // when frames reach the screen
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
            divisor = step(player & 3, presentAt(FrameClock.frameStartNs, System.nanoTime()), zombie.core.PerformanceSettings.getLockFPS());
        } catch (Throwable t) { smoothGuard.fail(t); }
        return divisor;
    }

    /** Render thread: the learned time from a frame's start to the end of the swap that showed it; 0 until one is measured. */
    private static volatile long leadNs;

    static void presented(long ns) {
        if (ns <= 0 || ns > 250_000_000L) return;
        long l = leadNs;
        leadNs = l == 0 ? ns : l + (ns - l) / 16;
    }

    /** When the frame being built is expected on screen; now when its start or the lead is unknown. */
    static long presentAt(long frameStartNs, long now) {
        long l = leadNs;
        return frameStartNs > 0 && l > 0 ? frameStartNs + l : now;
    }

    /** The divisor for the player's follow up to the sample time; infinite (no movement) when that time has not advanced. */
    static float step(int player, long at, int lockFps) {
        long last = lastNs[player];
        if (last != 0 && at <= last) return Float.POSITIVE_INFINITY;
        lastNs[player] = at;
        return followDivisor(last == 0 ? 0 : at - last, lockFps);
    }

    static float picked(float off, float look) { return off + look; }

    /** In place of IsoCamera.getOffX(player) in XToIso / YToIso: the offset without PlayerCamera.getOffX's truncation. */
    public static float pickOffX(int player) {
        if (smoothGuard.on) try {
            var c = zombie.iso.IsoCamera.cameras[player];
            return picked(c.offX, c.rightClickX);
        } catch (Throwable t) { smoothGuard.fail(t); }
        return zombie.iso.IsoCamera.getOffX(player);
    }

    public static float pickOffY(int player) {
        if (smoothGuard.on) try {
            var c = zombie.iso.IsoCamera.cameras[player];
            return picked(c.offY, c.rightClickY);
        } catch (Throwable t) { smoothGuard.fail(t); }
        return zombie.iso.IsoCamera.getOffY(player);
    }

    static byte[] rewritePicking(byte[] classFile, ClassLoader loader) {
        byte[] out = classFile;
        for (String xy : new String[] {"X", "Y"}) out = Edit.in(out, loader, "zombie/iso/IsoUtils", xy + "ToIso(IFFF)F", Edit.at(2, new Edit.Spot("camera offset", e -> e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals("zombie/iso/IsoCamera") && (i.name().equalsString("getOffX") || i.name().equalsString("getOffY")) && i.type().equalsString("(I)F")),
            (cb, e, _) -> cb.invokestatic(ClassDesc.of("pzbutter.CameraPixels"), ((InvokeInstruction) e).name().equalsString("getOffX") ? "pickOffX" : "pickOffY", MethodTypeDesc.ofDescriptor("(I)F"))));
        if (out != null) smoothGuard.arm();   // the rewrite runs only when the key is on
        return out;
    }

    /** In place of the second. */
    public static float followAgain() { return divisor; }

    static void forgetTimes() { java.util.Arrays.fill(lastNs, 0); divisor = STOCK_FOLLOW; leadNs = 0; }

    static final String CAMERA = "zombie/iso/PlayerCamera";

    /** The first two "ldc 15.0f; fdiv" of update(), before anything else it does with its offsets. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var self = ClassDesc.of("pzbutter.CameraPixels");
        byte[] out = Edit.in(classFile, loader, CAMERA, "update()V", Edit.at(Edit.atLeast(2), Edit.constant(STOCK_FOLLOW), (cb, e, n) -> {
            if (n == 0) cb.aload(0).getfield(ClassDesc.ofInternalName(CAMERA), "playerIndex", ConstantDescs.CD_int).invokestatic(self, "follow", MethodTypeDesc.ofDescriptor("(I)F"));
            else if (n == 1) cb.invokestatic(self, "followAgain", MethodTypeDesc.of(ConstantDescs.CD_float));
            else cb.with(e);
        }));
        if (out != null) smoothGuard.arm();   // the rewrite runs only when the key is on
        return out;
    }
}

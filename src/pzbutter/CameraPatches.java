package pzbutter;

import java.lang.invoke.VarHandle;
import me.zed_0xff.zombie_buddy.Patch;

/** PlayerCamera.update holder (game thread: IsoPlayer.updateInternal2 1035, IsoCamera.updateAll). */
@On(Threads.Kind.ANY)
public final class CameraPatches {
    private CameraPatches() {}

    public static void init() {
        Features.run("CameraPixels", CameraPixels::init);
    }

    static boolean bound;
    private static VarHandle xfH, yfH;

    @Patch(className = "zombie.iso.PlayerCamera", methodName = "update")
    @Uses({"driveLookSmooth", "cameraScreenPixels", "driveTrace"})
    public static class Update {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { CameraPatches.onEnter(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { CameraPatches.onExit(self); }
    }

    private static boolean bind() {
        if (!bound) {
            bound = true;
            xfH = Game.field(zombie.iso.PlayerCamera.class, "rightClickXf", float.class);
            yfH = Game.field(zombie.iso.PlayerCamera.class, "rightClickYf", float.class);
        }
        if (xfH != null && yfH != null) return true;
        CameraPixels.smoothGuard.on = false;
        CameraPixels.pixelGuard.on = false;
        return false;
    }

    public static void onEnter(Object self) {
        if (DriveTrace.guard.on) DriveTrace.record(self);
    }

    public static void onExit(Object self) {
        boolean smooth = CameraPixels.smoothGuard.on, pixels = CameraPixels.pixelGuard.on;
        if (!smooth && !pixels) return;
        try {
            if (!(self instanceof zombie.iso.PlayerCamera cam) || !bind()) return;
            float xf = (float) xfH.get(cam), yf = (float) yfH.get(cam);
            float zoom = zombie.core.Core.getInstance().getZoom(cam.playerIndex);
            cam.rightClickX = CameraPixels.publish(xf, zoom, smooth, pixels);
            cam.rightClickY = CameraPixels.publish(yf, zoom, smooth, pixels);
        } catch (Throwable t) {
            (smooth ? CameraPixels.smoothGuard : CameraPixels.pixelGuard).fail(t);
        }
    }

    static void resetForTest() {
        CameraPixels.smoothGuard.on = false;
        CameraPixels.pixelGuard.on = false;
        bound = false;
        xfH = yfH = null;
        CameraPixels.forgetTimes();
        DriveTrace.resetForTest();
    }
}

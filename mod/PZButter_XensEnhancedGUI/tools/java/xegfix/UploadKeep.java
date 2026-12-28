package xegfix;

import java.nio.ByteBuffer;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * XEG's 3D menu scene hands each converted light map straight to glTexImage2D and holds it nowhere: a garbage collection during the
 * upload frees the memory the driver is reading, and the game crashes. The newest one is held until the next is made (render thread only).
 */
public final class UploadKeep {
    private UploadKeep() {}

    public static ByteBuffer kept;

    @Patch(className = "xeg.camera.XEGSceneAsset", methodName = "lightHalf")
    public static class LightHalf {
        @Patch.OnExit
        public static void exit(@Patch.Return ByteBuffer copy) { kept = copy; }
    }
}

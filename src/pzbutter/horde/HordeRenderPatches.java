package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.Vector3f;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderShadows;

/** The crowd's hooks as ZombieBuddy patch holders (pz-horde's RenderModule): the moving-object pass is ours when the gates hold,
 * TextureDraw.drawModel's lazy batch, and the shadows the batch already drew are skipped. A false answer runs the game's own body. */
public final class HordeRenderPatches {
    private HordeRenderPatches() {}

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderMovingObjects")
    public static class RenderMovingObjects {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.renderOn) return false;
            try { return Crowd.renderMovingObjects((FBORenderCell) self); }
            catch (Throwable t) { Crowd.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.textures.TextureDraw", methodName = "drawModel")
    public static class DrawModel {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object ms) {
            try { return Lazy.draw((zombie.core.textures.TextureDraw) self, (zombie.core.skinnedmodel.ModelManager.ModelSlot) ms).booleanValue(); }
            catch (Throwable t) { Crowd.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderShadows", methodName = "addShadow")
    public static class AddShadow {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) float x, @Patch.Argument(1) float y,
                                    @Patch.Argument(2) float z, @Patch.Argument(3) Vector3f f, @Patch.Argument(4) float w,
                                    @Patch.Argument(5) float fm, @Patch.Argument(6) float bm, @Patch.Argument(7) float r,
                                    @Patch.Argument(8) float g, @Patch.Argument(9) float b, @Patch.Argument(10) float a,
                                    @Patch.Argument(11) boolean animal) {
            if (!Sched.renderOn) return false;
            try {
                return Crowd.addShadow((FBORenderShadows) self, x, y, z, f, w, fm, bm, r, g, b, a, animal);
            } catch (Throwable t) { Crowd.guard.fail(t); return false; }
        }
    }
}

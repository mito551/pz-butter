package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.Core;
import zombie.iso.IsoWorld;

/**
 * The perf module's hooks as ZombieBuddy patch holders (pz-horde's PerfModule; the call-site swaps live in HordePerfRewrites, the
 * Event.trigger replacement in LuaPatches' Trigger holder). A false answer runs the game's own body; every shim catches into
 * Events.guard.
 */
public final class HordePerfPatches {
    private HordePerfPatches() {}

    /** The perf module's world-exit registrations. */
    public static void init() {
        Panels.init(); Cars.init(); Mask.init(); Blood.init(); Pack.init(); Dolls.init();
    }

    // ---- the UI's frame rate ----

    @Patch(className = "zombie.core.Core", methodName = "StartFrameUI")
    public static class StartFrameUI {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Argument(0) Object c) {
            if (!Sched.perfOn) return;
            try { if (Ui.begin(ret, (Core) c)) ret = true; } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.Core", methodName = "EndFrameUI")
    public static class EndFrameUI {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Ui.end((Core) self); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.ui.UIManager", methodName = "render")
    public static class UiRender {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Panels.start(); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    // ---- vehicles: standing parts' bones ----

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "updateAnimationPlayer")
    public static class CarsUpdate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object p, @Patch.Argument(1) Object part) {
            if (!Sched.perfOn || !pzbutter.Settings.flag("hordeCars")) return false;
            try { return Cars.update((zombie.vehicles.BaseVehicle) self, (zombie.core.skinnedmodel.animation.AnimationPlayer) p, (zombie.vehicles.VehiclePart) part).booleanValue(); }
            catch (Throwable t) { Events.guard.fail(t); return false; }
        }
    }

    // ---- the weather mask ----

    @Patch(className = "zombie.iso.weather.fx.WeatherFxMask", methodName = "drawFxMask")
    public static class MaskDraw {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int p) {
            if (!Sched.perfOn || !pzbutter.Settings.flag("hordeMask")) return false;
            try { return Mask.draw(p).booleanValue(); } catch (Throwable t) { Events.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) int p) {
            if (!Sched.perfOn) return;
            try { Mask.drawn(p); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    // ---- blood ----

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderOneLevel_Blood")
    public static class PackChunk {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object c, @Patch.Argument(1) int z,
                                    @Patch.Argument(2) int x0, @Patch.Argument(3) int y0, @Patch.Argument(4) int x1,
                                    @Patch.Argument(5) int y1) {
            if (!Sched.perfOn) return false;
            try { return Pack.chunk((zombie.iso.fboRenderChunk.FBORenderCell) self, (zombie.iso.IsoChunk) c, z, x0, y0, x1, y1); }
            catch (Throwable t) { Events.guard.fail(t); return false; }
        }
    }

    // ---- mannequins ----

    @Patch(className = "zombie.iso.objects.IsoMannequin", methodName = "syncModel")
    public static class DollsSync {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Dolls.sync((zombie.iso.objects.IsoMannequin) self); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    // ---- early: loads moved out of sight ----

    @Patch(className = "zombie.core.textures.TextureIDAssetManager", methodName = "startLoading")
    public static class EarlyAsk {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) Object a) {
            if (!Sched.perfOn) return;
            try { Early.ask((zombie.core.textures.TextureIDAssetManager) self, (zombie.asset.Asset) a); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.asset.FileTask_LoadImageData", methodName = "call")
    public static class EarlyMips {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Object v = Early.mips(ret, (zombie.asset.FileTask_LoadImageData) self); if (v != ret) ret = v; }
            catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "init")
    public static class EarlyBeasts {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Early.beasts((IsoWorld) self); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }
}

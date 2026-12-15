package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.characters.IsoPlayer;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;

/**
 * The horde hooks on methods Butter's own holders already patch. ZombieBuddy takes one patch per method, so those holders call these
 * (each answers "not mine" when its module is off or throws, and the game's or Butter's own path runs). The order at every site is:
 * the horde answer first, then Butter's own.
 */
public final class HordeHooks {
    private HordeHooks() {}

    /** MovingObjectUpdateScheduler.startFrame: the module gates, the scheduler's frame start, the core frame counter. */
    public static void startFrame(Object self) {
        try {
            if (pzbutter.Settings.hordeArmed("horde") || pzbutter.Settings.hordeArmed("hordeSched")) {
                try { Sched.gates(); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
            if (pzbutter.Settings.hordeArmed("hordeSched")) {
                try { Sched.start(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
            if (pzbutter.Settings.hordeArmed("horde")) {
                try { HordeCore.startFrame(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
        } catch (Throwable t) { HordeCore.guard.fail(t); }
    }

    /** getUpdateSchedulerSimulationLevelForObject: the level the horde scheduler gives the object, or null. */
    public static Object level(Object self, Object o, float fps) {
        if (!Sched.scan) return null;
        try { return Sched.level(self, o, fps); } catch (Throwable t) { Sched.guard.fail(t); return null; }
    }

    /** UpdateBucket.update(int): true when the horde scheduler ran the bucket's frame. */
    public static boolean update(Object self, int frame) {
        if (!Sched.on) return false;
        try { return Sched.update(self, frame); } catch (Throwable t) { Sched.guard.fail(t); return false; }
    }

    /** UpdateBucket.postupdate(int): true when the horde scheduler did the post-update. */
    public static boolean postupdate(Object self, int frame) {
        if (!Sched.on) return false;
        try { return Sched.postupdate(self, frame); } catch (Throwable t) { Sched.guard.fail(t); return false; }
    }

    /** IsoWorld.sceneCullZombies: true when the horde scheduler culled. */
    public static boolean cull(Object world) {
        if (!Sched.on) return false;
        try { return Sched.cull((IsoWorld) world); } catch (Throwable t) { Sched.guard.fail(t); return false; }
    }

    /** IsoMovingObject.separate: true when the horde scheduler handled the push-apart. */
    public static boolean separate(Object self) {
        if (!Sched.on) return false;
        try { return Sched.separate((IsoMovingObject) self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
    }

    /** IsoPlayer.updateLOS: true when the horde scheduler ran the sight pass. */
    public static boolean los(Object player) {
        if (!Sched.on) return false;
        try { return Sched.los((IsoPlayer) player); } catch (Throwable t) { Sched.guard.fail(t); return false; }
    }

    /** StateMachine.getMinimumSimulationLevel: the answer from the fast table, or null. */
    public static Object minSimLevel(Object self) {
        if (!Fast.on()) return null;
        try { return Fast.minSimLevel((zombie.ai.StateMachine) self); } catch (Throwable t) { Sched.guard.fail(t); return null; }
    }

    /** IsoGameCharacter.isLocal: the answer from the fast table, or null. */
    public static Boolean local(Object self) {
        if (!Fast.on()) return null;
        try { return Fast.local((zombie.characters.IsoGameCharacter) self); } catch (Throwable t) { Sched.guard.fail(t); return null; }
    }

    // ---- render module ----

    /** FBORenderCell.renderMovingObjects: true when the crowd's pass drew the moving objects. */
    public static boolean renderMoving(Object cell) {
        if (!Sched.renderOn) return false;
        try { return Crowd.renderMovingObjects((zombie.iso.fboRenderChunk.FBORenderCell) cell); }
        catch (Throwable t) { Crowd.guard.fail(t); return false; }
    }

    // ---- animation module ----

    /** AnimationPlayer.updateAnimation_StandardAnimation: true when the horde's flat bone pass did the update. */
    public static boolean standard(Object player, float dt) {
        try { return Bones.standard(player, dt); } catch (Throwable t) { Bones.guard.fail(t); return false; }
    }

    /** The game is about to rewrite the player's matrices (updateMultiTrackBoneTransforms): the horde's flat copy goes stale. */
    public static void game(Object player) {
        try { Bones.game(player); } catch (Throwable t) { Bones.guard.fail(t); }
    }

    // ---- perf module ----

    public static void earlyAsk(Object manager, Object asset) {
        if (!Sched.perfOn) return;
        try { Early.ask((zombie.core.textures.TextureIDAssetManager) manager, (zombie.asset.Asset) asset); } catch (Throwable t) { Events.guard.fail(t); }
    }

    /** FileTask_LoadImageData.call's result, passed through the early mip step. */
    public static Object earlyMips(Object ret, Object task) {
        if (ret == null || !Sched.perfOn) return ret;
        try { return Early.mips(ret, (zombie.asset.FileTask_LoadImageData) task); } catch (Throwable t) { Events.guard.fail(t); return ret; }
    }

    public static void earlyBeasts(Object world) {
        if (!Sched.perfOn) return;
        try { Early.beasts((IsoWorld) world); } catch (Throwable t) { Events.guard.fail(t); }
    }

    /** FBORenderCell.renderOneLevel_Blood: true when the horde pack drew the chunk's blood. */
    public static boolean packChunk(Object cell, Object chunk, int z, int x0, int y0, int x1, int y1) {
        if (!Sched.perfOn) return false;
        try { return Pack.chunk((zombie.iso.fboRenderChunk.FBORenderCell) cell, (zombie.iso.IsoChunk) chunk, z, x0, y0, x1, y1); }
        catch (Throwable t) { Events.guard.fail(t); return false; }
    }

    public static void uiStart() {
        if (!Sched.perfOn) return;
        try { Panels.start(); } catch (Throwable t) { Events.guard.fail(t); }
    }

    /** BaseVehicle.updateAnimationPlayer: true when the horde skipped the standing part's bones. */
    public static boolean carsUpdate(Object vehicle, Object player, Object part) {
        try {
            if (!Sched.perfOn || !pzbutter.Settings.flag("hordeCars")) return false;
            return Cars.update((zombie.vehicles.BaseVehicle) vehicle, (zombie.core.skinnedmodel.animation.AnimationPlayer) player, (zombie.vehicles.VehiclePart) part).booleanValue();
        } catch (Throwable t) { Events.guard.fail(t); return false; }
    }
}

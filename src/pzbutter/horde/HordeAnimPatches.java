package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.animation.AnimationPlayer;

/**
 * The animation hooks as ZombieBuddy patch holders (pz-horde's AnimModule, Act.patch and Prep.patch; performRenderCharacter is
 * below). Every "ensure" hook only needs the player, so one holder per game method answers for all of its overloads. A holder
 * whose answer is false lets the game's own body run unchanged; each shim catches its own Throwable into Bones.guard.
 */
public final class HordeAnimPatches {
    private HordeAnimPatches() {}

    static final String AP = "zombie.core.skinnedmodel.animation.AnimationPlayer";
    static final String AT = "zombie.core.skinnedmodel.animation.AnimationTrack";

    // ---- the standard update ----

    @Patch(className = HordeAnimPatches.AP, methodName = "updateAnimation_StandardAnimation")
    public static class Standard {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) float dt) {
            try { return Bones.standard(self, dt); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "updateMultiTrackBoneTransforms_DeferredMovementOnly")
    public static class DeferredOnly {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            try { return Bones.deferredOnly(self); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    // ---- the pose reads ----

    @Patch(className = HordeAnimPatches.AT, methodName = "updatePose")
    public static class SkipPose {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            try { return Bones.skipPose(self); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = HordeAnimPatches.AT, methodName = "get")
    public static class TrackGet {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) int bone, @Patch.Argument(1) Object a,
                                 @Patch.Argument(2) Object b, @Patch.Argument(3) Object c) {
            try { Bones.trackGet(self, bone, a, b, c); } catch (Throwable t) { Bones.guard.fail(t); }
        }
    }

    // ---- ensure before any bone read ----

    @Patch(className = HordeAnimPatches.AP, methodName = "getModelTransformAt")
    public static class EnsureModelTransform {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getTwistBoneAt")
    public static class EnsureTwistBone {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getBone")
    public static class EnsureBone {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "GetPropBoneMatrix")
    public static class EnsurePropBone {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getBoneTransformAt")
    public static class EnsureBoneTransformAt {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getBoneTransform")
    public static class EnsureBoneTransform {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getBoneModelTransform")
    public static class EnsureBoneModelTransform {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "getSkinTransforms")
    public static class EnsureSkinTransforms {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "setIsoGameCharacter")
    public static class EnsureSetCharacter {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.ensure(self); }
    }

    // ---- the game rewrites the matrices now ----

    @Patch(className = HordeAnimPatches.AP, methodName = "transformRootChildBones")
    public static class GameRootChild {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.game(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "updateRagdollInternal")
    public static class GameRagdoll {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.game(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "updateAnimation_SharedSkeleTrack")
    public static class GameSharedSkele {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.game(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "updateMultiTrackBoneTransforms")
    public static class GameMultiTrack {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.game(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "copyBoneTransformsFromParentPlayer")
    public static class Parent {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.parent(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "resetBoneModelTransforms")
    public static class DropReset {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.drop(self); }
    }

    @Patch(className = HordeAnimPatches.AP, methodName = "onReleased")
    public static class DropReleased {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Bones.drop(self); }
    }

    // ---- Act: conditions and nodes ----

    @Patch(className = "zombie.characters.action.conditions.CharacterVariableCondition", methodName = "passes")
    public static class Passes {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object x, @Patch.Argument(1) Object st,
                                    @Patch.Local("v") Boolean v) {
            if (!Sched.animOn) return false;
            try {
                v = Act.passes((zombie.characters.action.conditions.CharacterVariableCondition) self,
                    (zombie.characters.action.ActionContext) x, (zombie.characters.action.ActionState) st);
                return v != null;
            } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Boolean v) {
            if (v != null) ret = v.booleanValue();
        }
    }

    @Patch(className = "zombie.characters.action.ActionStateContainer", methodName = "evaluateCurrentState")
    public static class Evaluate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object x) {
            if (!Sched.animOn) return false;
            try {
                return Act.evaluate((zombie.characters.action.ActionStateContainer) self,
                    (zombie.characters.action.ActionContext) x);
            } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator", methodName = "update")
    public static class Animator {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) float dt) {
            if (!Sched.animOn) return false;
            try { return Act.animator((zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator) self, dt); }
            catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandlePool", methodName = "getOrCreate")
    public static class Handle {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object name, @Patch.Local("h") AnimationVariableHandle h) {
            if (!Sched.animOn) return false;
            try {
                AnimationVariableHandle c = name instanceof String s ? Act.cached(s) : null;
                if (c == null) return false;
                h = c; return true;
            } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object name, @Patch.Return(readOnly = true) AnimationVariableHandle ret) {
            if (name instanceof String s) Act.learn(s, ret);
        }
    }

    // ---- Prep: model preparation ----

    @Patch(className = HordeAnimPatches.SR, methodName = "initModel")
    public static class Slot {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { Prep.slot(self); }
    }

    @Patch(className = HordeAnimPatches.RD, methodName = "initMatrixPalette")
    public static class Palette {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            try { return Prep.palette(self).booleanValue(); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = HordeAnimPatches.RD, methodName = "init")
    public static class Init {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            try {
                Boolean own = Prep.init(self);
                if (own == null || !own.booleanValue()) return false;
                r = self;
                return true;
            } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = HordeAnimPatches.SR, methodName = "UpdateCharacter")
    public static class NoProps {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object pr, @Patch.Argument(1) boolean b) {
            try { return Prep.noProps(self, pr, b); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.Model", methodName = "setLightsInst")
    public static class NoLights {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object s, @Patch.Argument(1) int n) {
            try { return Prep.noLights(self, s, n); } catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    // ---- Draw: the render thread's real models ----

    @Patch(className = HordeAnimPatches.SR, methodName = "performRenderCharacter")
    public static class Character {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            try { return Draw.character(self).booleanValue(); }
            catch (Throwable t) { Bones.guard.fail(t); return false; }
        }
    }

    static final String SR = "zombie.core.skinnedmodel.model.ModelSlotRenderData";
    static final String RD = "zombie.core.skinnedmodel.advancedanimation.AnimatedModel$AnimatedModelInstanceRenderData";
}

package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;

/**
 * The scheduler's hooks as ZombieBuddy patch holders (pz-horde's SchedModule; startFrame lives in HordeCorePatches, the
 * getECSComponent call-site swap inside separate() is a FastTransform rewrite). When a hook has no answer it returns false and
 * the game's own body runs unchanged; every shim catches its own Throwable into Sched.guard.
 */
public final class HordeSchedPatches {
    private HordeSchedPatches() {}

    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "getUpdateSchedulerSimulationLevelForObject")
    public static class Level {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object o, @Patch.Argument(1) float fps,
                                    @Patch.Local("r") Object r) {
            if (!Sched.scan) return false;
            try { Object ans = Sched.level(self, o, fps); if (ans == null) return false; r = ans; return true; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) zombie.UpdateSchedulerSimulationLevel ret,
                                @Patch.Local("r") Object r) {
            if (r != null) ret = (zombie.UpdateSchedulerSimulationLevel) r;
        }
    }

    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "removeObject")
    public static class Removed {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) Object o) {
            try { Sched.removed(self, o); } catch (Throwable t) { Sched.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "add")
    public static class Add {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object o) {
            if (!Sched.scan) return false;
            try { return Sched.add(self, o); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "update")
    public static class Update {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame) {
            if (!Sched.on) return false;
            try { return Sched.update(self, frame); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "postupdate")
    public static class Postupdate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame) {
            if (!Sched.on) return false;
            try { return Sched.postupdate(self, frame); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "sceneCullZombies")
    public static class Cull {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.on) return false;
            try { return Sched.cull((IsoWorld) self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.iso.IsoMovingObject", methodName = "separate")
    public static class Separate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.on) return false;
            try { return Sched.separate((IsoMovingObject) self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.characters.IsoPlayer", methodName = "updateLOS")
    public static class Los {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.on) return false;
            try { return Sched.los((IsoPlayer) self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.characters.IsoPlayer", methodName = "TestZombieSpotPlayer")
    public static class Spot {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object c) {
            if (!Sched.on) return false;
            try {
                Boolean cheap = Sched.spot((IsoPlayer) self, (IsoMovingObject) c);
                if (cheap != null) return cheap.booleanValue();
                return !Sched.spotDue((IsoPlayer) self, (IsoMovingObject) c);   // the original body runs under our time step; exit restores
            } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object c) {
            try { Sched.spotExit((IsoPlayer) self, (IsoMovingObject) c); } catch (Throwable t) { Sched.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.IsoPhysicsObject", methodName = "postupdate")
    public static class Gib {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.on) return false;
            try { return Sched.gib(self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "updateVocalProperties")
    public static class Vocals {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!Sched.on) return false;
            try { return Sched.vocals((IsoZombie) self); } catch (Throwable t) { Sched.guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderCell", methodName = "renderInternal")
    public static class RenderInternal {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!Sched.on) return;
            try { Sched.renderBegin(self); } catch (Throwable t) { Sched.guard.fail(t); }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self) {
            if (!Sched.on) return;
            try { Sched.renderEnd(self); } catch (Throwable t) { Sched.guard.fail(t); }
        }
    }

    // ---- the fast getters ----

    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "getStateMachineComponent")
    public static class Sm {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            if (!Fast.on()) return false;
            try { r = Fast.sm((IsoGameCharacter) self); return r != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "isRemote")
    public static class Remote {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("v") Boolean v) {
            if (!Fast.on()) return false;
            try { v = Fast.remote((IsoGameCharacter) self); return v != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Boolean v) {
            if (v != null) ret = v.booleanValue();
        }
    }

    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "isLocal")
    public static class Local {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("v") Boolean v) {
            if (!Fast.on()) return false;
            try { v = Fast.local((IsoGameCharacter) self); return v != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Boolean v) {
            if (v != null) ret = v.booleanValue();
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "getOwner")
    public static class Owner {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            if (!Fast.on()) return false;
            try { r = Fast.owner((IsoZombie) self); return r != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "getNetworkCharacterAI", strictMatch = true)
    public static class Ai {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            if (!Fast.on()) return false;
            try { r = Fast.ai((IsoZombie) self); return r != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "isVehicleBetween")
    public static class Vehicle {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) float x, @Patch.Argument(1) float y,
                                    @Patch.Argument(2) float h, @Patch.Local("v") Integer v) {
            if (!Fast.on()) return false;
            try { v = Fast.vehicle((IsoZombie) self, x, y, h); return v >= 0; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Integer v) {
            if (v != null && v.intValue() >= 0) ret = v.intValue() == 1;
        }
    }

    @Patch(className = "zombie.ai.StateMachine", methodName = "getMinimumSimulationLevel")
    public static class MinSimLevel {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("r") Object r) {
            if (!Fast.on()) return false;
            try { r = Fast.minSimLevel((zombie.ai.StateMachine) self); return r != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) zombie.UpdateSchedulerSimulationLevel ret,
                                @Patch.Local("r") Object r) {
            if (r != null) ret = (zombie.UpdateSchedulerSimulationLevel) r;
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "isSolidForSeparate")
    public static class SolidForSeparate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("v") Boolean v) {
            if (!Fast.on()) return false;
            try { v = Fast.solidForSeparate((IsoZombie) self); return v != null; }
            catch (Throwable t) { Sched.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("v") Boolean v) {
            if (v != null) ret = v.booleanValue();
        }
    }
}

package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

@Uses({"devCensus"})
@On(Threads.Kind.ANY)
public final class CensusPatches {
    private CensusPatches() {}

    @Patch(className = "zombie.characters.IsoZombie", methodName = "preupdate")   // the override: the bucket's virtual call, the whole update inside
    public static class PreUpdate {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.enter(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.exit(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }
    }

    @Patch(className = "zombie.characters.ecs.ECSEntity", methodName = "frameStep")   // 42.22: frameStep is a default method of the ECS entity interface (42.21: IsoMovingObject)
    public static class FrameStep {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.enter(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.exit(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }
    }

    @Patch(className = "zombie.characters.IsoZombie", methodName = "update")   // the override: the bucket's virtual call, the whole update inside
    public static class Update {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.enter(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) {
            if (Census.guard.on) {
                try { Census.exit(self); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }
    }

    /** C-010: the pre-work is everything IsoWorld.updateInternal does before its single call to updateWorld (R0, javap, 42.22: offset 367). */
    @Patch(className = "zombie.iso.IsoWorld", methodName = "updateInternal")
    public static class PreStart {
        @Patch.OnEnter
        public static void enter() {
            if (Census.guard.on) {
                try { Census.enterPre(); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }

        /** updateWorld normally ends the window; this closes it when updateInternal returns or throws without reaching it. */
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() {
            if (Census.guard.on) {
                try { Census.exitPre(); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }
    }

    @Patch(className = "zombie.iso.IsoWorld", methodName = "updateWorld")
    public static class PreEnd {
        @Patch.OnEnter
        public static void enter() {
            if (Census.guard.on) {
                try { Census.exitPre(); }
                catch (Throwable t) { Census.guard.fail(t); }
            }
        }
    }
}

package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;

/**
 * The core hooks as ZombieBuddy patch holders (pz-horde's CoreModule). The advice is inlined into the game class, so each
 * holder is one call into a shim that catches its own Throwable and answers its key first (pzbutter's On/Uses annotations are
 * package-private, so the gate lives in the shim; SpriteRenderer's ret hooks are pz-butter's GpuTimer already).
 */
public final class HordeCorePatches {
    private HordeCorePatches() {}

    @Patch(className = "zombie.characters.IsoZombie", methodName = "resetForReuse")
    public static class Reuse {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!pzbutter.Settings.hordeArmed("horde")) return;
            try { HordeCore.reuse(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "startFrame")
    public static class StartFrame {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            // one hook for both consumers (SchedModule and CoreModule both headed this method in pz-horde)
            if (pzbutter.Settings.hordeArmed("horde") || pzbutter.Settings.hordeArmed("hordeSched")) {
                try { Sched.gates(); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
            if (pzbutter.Settings.hordeArmed("hordeSched")) {
                try { Sched.start(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
            if (pzbutter.Settings.hordeArmed("horde")) {
                try { HordeCore.startFrame(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
            }
        }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "exit")
    public static class WorldExit {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) {
            if (!pzbutter.Settings.hordeArmed("horde")) return;
            try { HordeCore.exit(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
        }
    }
}

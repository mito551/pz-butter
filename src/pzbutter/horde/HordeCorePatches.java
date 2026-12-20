package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;

/**
 * The core hooks as ZombieBuddy patch holders (pz-horde's CoreModule). The advice is inlined into the game class, so each
 * holder is one call into a shim that catches its own Throwable and answers its key first (pzbutter's On/Uses annotations are
 * package-private, so the gate lives in the shim; SpriteRenderer's ret hooks are pz-butter's GpuTimer already).
 */
@pzbutter.Uses({"horde"})
@pzbutter.On(pzbutter.Threads.Kind.ANY)
public final class HordeCorePatches {
    private HordeCorePatches() {}

    @Patch(className = "zombie.characters.IsoZombie", methodName = "resetForReuse")
    public static class Reuse {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            try { if (!pzbutter.Settings.hordeArmed("horde")) return; HordeCore.reuse(self); } catch (Throwable t) { HordeCore.guard.fail(t); }
        }
    }


    /** IngameState.exit is hooked once, by DeliveryPatches.WorldExit (ZombieBuddy takes one patch per method); its exit advice calls this. */
    public static void worldExit(Object self) {
        try {
            if (!pzbutter.Settings.hordeArmed("horde")) return;
            HordeCore.exit(self);
        } catch (Throwable t) { HordeCore.guard.fail(t); }
    }
}

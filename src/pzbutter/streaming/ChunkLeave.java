package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** The one hook on a chunk leaving the map. The game calls removeFromWorld before it queues the chunk for storing, so work that still waits for the chunk runs here. */
public final class ChunkLeave {
    private ChunkLeave() {}

    @Patch(className = "zombie.iso.IsoChunk", methodName = "removeFromWorld", strictMatch = true)
    @Uses({"squareDefer", "lootDefer"})
    @On(Threads.Kind.MAIN)
    public static class Leave {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            SquareDefer.leaving(self);   // first: a mod's square handler may still look at the container
            LootDefer.leaving(self);
        }
    }
}

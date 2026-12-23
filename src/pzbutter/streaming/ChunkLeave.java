package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * The hooks on a chunk that goes out: it leaves the map, or its contents are written. The game calls removeFromWorld before it queues the
 * chunk for storing, so work that still waits for the chunk runs here. Every write, to the disk, for a hot save or for a player who
 * downloads the chunk, goes through one Save method; while something still waits for the chunk that is on the game thread.
 */
@On(Threads.Kind.ANY)   // the save threads write too; what is called here checks for the game thread
public final class ChunkLeave {
    private ChunkLeave() {}

    @Patch(className = "zombie.iso.IsoChunk", methodName = "removeFromWorld", strictMatch = true)
    @Uses({"squareDefer", "lootDefer"})
    public static class Leave {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            SquareDefer.leaving(self);   // first: a mod's square handler may still look at the container
            LootDefer.leaving(self);
        }
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "Save", strictMatch = true)
    @Uses({"squareDefer", "lootDefer"})
    public static class Write {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) java.nio.ByteBuffer bb, @Patch.Argument(1) java.util.zip.CRC32 crc, @Patch.Argument(2) boolean hot) {
            SquareDefer.written(self);
            LootDefer.leaving(self);
        }
    }
}

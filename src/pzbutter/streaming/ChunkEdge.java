package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * chunkEdgeSlack: the loaded area moves each time the player crosses a chunk edge, which stores one row of chunks and loads another.
 * On foot it now moves only once the player is a few tiles past the edge, so walking along an edge does not reload anything.
 */
public final class ChunkEdge {
    private ChunkEdge() {}

    public static final Guard guard = new Guard("chunkEdgeSlack");
    private static int tiles;

    @Guarded("guard")
    static void init() {
        tiles = Settings.num("chunkEdgeSlack");
        guard.on = Settings.enabled && tiles > 0;   // a number key: Guard.arm reads a flag
    }

    /** True when every axis that left the centre chunk did so by one chunk and by less than {@code tiles}. */
    static boolean wait(float x, float y, int worldX, int worldY, int tiles) {
        if (tiles <= 0) return false;
        int dx = (int) Math.floor(x / 8) - worldX, dy = (int) Math.floor(y / 8) - worldY;
        if (dx == 0 && dy == 0 || Math.abs(dx) > 1 || Math.abs(dy) > 1) return false;
        return (dx == 0 || past(x, worldX, dx) < tiles) && (dy == 0 || past(y, worldY, dy) < tiles);
    }

    /** Tiles beyond the edge of chunk {@code world} towards {@code d}. */
    private static float past(float at, int world, int d) { return d > 0 ? at - (world + 1) * 8 : world * 8 - at; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean hold(Object map, Object chr) {
        if (!Threads.main() || !(chr instanceof zombie.characters.IsoPlayer p) || p.getVehicle() != null) return false;
        if (zombie.network.GameServer.server || zombie.network.GameClient.client || zombie.characters.IsoPlayer.numPlayers > 1) return false;
        if (Settings.flag("chunkGridFollowView")) return false;   // it moves the target itself
        zombie.iso.IsoChunkMap m = (zombie.iso.IsoChunkMap) map;
        return wait(p.getX(), p.getY(), m.worldX, m.worldY, tiles);
    }

    @Patch(className = "zombie.iso.IsoChunkMap", methodName = "ProcessChunkPos", strictMatch = true)
    @Uses({"chunkEdgeSlack", "chunkGridFollowView", "chunkHandoffRest"})
    @On(Threads.Kind.MAIN)
    public static class Process {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object chr, @Patch.Local("t0") long t0) {
            if (ChunkPacer.restOn) t0 = System.nanoTime();
            return hold(self, chr);
        }

        @Patch.OnExit
        public static void exit(@Patch.Local("t0") long t0) {
            if (t0 != 0L) ChunkPacer.noteScroll(t0);
        }
    }
}

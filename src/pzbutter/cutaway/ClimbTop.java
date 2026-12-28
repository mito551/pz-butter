package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;

/**
 * buildingsInFrontTop: to find the buildings in front of a point, the game climbs from ten squares around it through the empty air above up to
 * level 32, for every point of interest in every frame with movement. Above the highest level of all loaded chunks there is no square, so a
 * climb ends there. The level is read once per pass; IsoChunkMap.maxHeight will not do, it is not updated when a player builds higher.
 */
@On(Threads.Kind.ANY)
public final class ClimbTop {
    private ClimbTop() {}

    public static final Guard guard = Guard.auto("buildingsInFrontTop");
    private static final int NONE = Integer.MAX_VALUE;
    /** Only set while CalculateBuildingsToCollapse runs (game thread). */
    private static int top = NONE;
    private static int skipped;
    private static final LongAdder WORK = Work.counter("buildingsInFrontTop");

    private static final class MapF {
        static final VarHandle A = Game.field(IsoChunkMap.class, "chunksSwapA", IsoChunk[].class);
        static final VarHandle B = Game.field(IsoChunkMap.class, "chunksSwapB", IsoChunk[].class);
        static final VarHandle READ_A = Game.field(IsoChunkMap.class, "readBufferA", boolean.class);
        static final boolean OK = A != null && B != null && READ_A != null;
    }

    /** CalculateBuildingsToCollapse entry. */
    @Guarded(value = "guard", check = true)
    public static void open() {
        Threads.assertMain("buildingsInFrontTop");
        top = top(IsoWorld.instance.currentCell);
    }

    /** CalculateBuildingsToCollapse exit, also when it threw. */
    public static void close() {
        try {
            top = NONE;
            int s = skipped;
            if (s > 0) { skipped = 0; WORK.add(s); }
        } catch (Throwable t) { guard.fail(t); }
    }

    static int top(IsoCell cell) {
        int t = Integer.MIN_VALUE;
        int w = IsoChunkMap.chunkGridWidth, grid = w * w;
        IsoChunkMap[] maps = cell.chunkMap;
        if (MapF.OK) {
            for (int n = 0, np = IsoPlayer.numPlayers; n < np; n++) {
                IsoChunkMap map = maps[n];
                if (map.ignore) continue;
                IsoChunk[] chunks = (IsoChunk[]) ((boolean) MapF.READ_A.get(map) ? MapF.A.get(map) : MapF.B.get(map));
                if (chunks == null) continue;
                int lim = Math.min(chunks.length, grid);
                int t0 = t, t1 = t, t2 = t, t3 = t;
                int i = 0;
                for (int end = lim - 3; i < end; i += 4) {
                    IsoChunk c0 = chunks[i], c1 = chunks[i + 1], c2 = chunks[i + 2], c3 = chunks[i + 3];
                    if (c0 != null) t0 = Math.max(t0, c0.maxLevel);
                    if (c1 != null) t1 = Math.max(t1, c1.maxLevel);
                    if (c2 != null) t2 = Math.max(t2, c2.maxLevel);
                    if (c3 != null) t3 = Math.max(t3, c3.maxLevel);
                }
                t = Math.max(Math.max(t0, t1), Math.max(t2, t3));
                for (; i < lim; i++) {
                    IsoChunk c = chunks[i];
                    if (c != null && c.maxLevel > t) t = c.maxLevel;
                }
            }
            return t;
        }
        for (int n = 0, np = IsoPlayer.numPlayers; n < np; n++) {
            IsoChunkMap map = maps[n];
            if (map.ignore) continue;
            for (int y = 0; y < w; y++)
                for (int x = 0; x < w; x++) {
                    IsoChunk c = map.getChunk(x, y);
                    if (c != null && c.maxLevel > t) t = c.maxLevel;
                }
        }
        return t;
    }

    public static boolean above(int z) {
        if (z <= top || !guard.on) return false;
        skipped++;
        return true;
    }

    @Patch(className = "zombie.iso.IsoCell", methodName = "GetBuildingsInFrontOfCharacterSquare")
    @Uses({"cutaway"})
    public static class Climb {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(2) int z) { return above(z); }
    }
}

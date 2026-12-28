package pzbutter;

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
    private static final LongAdder WORK = Work.counter("buildingsInFrontTop");

    /** CalculateBuildingsToCollapse entry. */
    @Guarded(value = "guard", check = true)
    public static void open() {
        Threads.assertMain("buildingsInFrontTop");
        top = top(IsoWorld.instance.currentCell);
    }

    /** CalculateBuildingsToCollapse exit, also when it threw. */
    public static void close() { top = NONE; }

    static int top(IsoCell cell) {
        int t = Integer.MIN_VALUE;
        for (int n = 0; n < IsoPlayer.numPlayers; n++) {
            IsoChunkMap map = cell.chunkMap[n];
            if (map.ignore) continue;
            for (int y = 0; y < IsoChunkMap.chunkGridWidth; y++)
                for (int x = 0; x < IsoChunkMap.chunkGridWidth; x++) {
                    IsoChunk c = map.getChunk(x, y);
                    if (c != null && c.maxLevel > t) t = c.maxLevel;
                }
        }
        return t;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean above(int z) {
        if (z <= top) return false;
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.iso.IsoCell", methodName = "GetBuildingsInFrontOfCharacterSquare")
    @Uses({"cutaway"})
    public static class Climb {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(2) int z) { return above(z); }
    }
}

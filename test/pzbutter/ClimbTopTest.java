package pzbutter;

import java.util.ArrayList;
import java.util.Random;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;

/** buildingsInFrontTop: above the highest level of the loaded chunks the game's own climb never finds anything. */
final class ClimbTopTest {
    static void run() throws Exception {
        var u = ModScanTest.unsafe();
        IsoCell cell = (IsoCell) u.allocateInstance(IsoCell.class);
        IsoChunkMap map = (IsoChunkMap) u.allocateInstance(IsoChunkMap.class), other = (IsoChunkMap) u.allocateInstance(IsoChunkMap.class);
        IsoChunk[] chunks = new IsoChunk[IsoChunkMap.chunkGridWidth * IsoChunkMap.chunkGridWidth];
        for (String n : new String[] {"chunksSwapA", "chunksSwapB"}) {
            Game.poke(IsoChunkMap.class, n, map, chunks);
            Game.poke(IsoChunkMap.class, n, other, new IsoChunk[] {chunk(u, 9)});
        }
        Game.poke(IsoCell.class, "chunkMap", cell, new IsoChunkMap[] {map, other, null, null});
        int players = IsoPlayer.numPlayers;
        boolean on = ClimbTop.guard.on;
        try {
            IsoPlayer.numPlayers = 1;
            Random r = new Random(5);
            for (int i = 0; i < chunks.length; i++) if (r.nextInt(5) != 0) chunks[i] = chunk(u, r.nextInt(3));
            chunks[chunks.length - 1] = chunk(u, 4);   // one tall building in the last corner
            assert ClimbTop.top(cell) == 4 : ClimbTop.top(cell);

            var climb = IsoCell.class.getDeclaredMethod("GetBuildingsInFrontOfCharacterSquare", int.class, int.class, int.class, boolean.class, ArrayList.class);
            climb.setAccessible(true);
            var found = new ArrayList<>();
            int tiles = IsoChunkMap.chunkGridWidth * 8;
            for (int i = 0; i < 20_000; i++) climb.invoke(cell, r.nextInt(tiles + 8) - 4, r.nextInt(tiles + 8) - 4, 5 + r.nextInt(27), r.nextBoolean(), found);
            assert found.isEmpty() && !cell.occludedByOrphanStructureFlag : "the game's climb from above the top found something";

            other.ignore = true;
            IsoPlayer.numPlayers = 2;
            assert ClimbTop.top(cell) == 4 : "a map that is not used does not count";

            zombie.iso.IsoWorld.instance.currentCell = cell;
            ClimbTop.guard.on = true;
            assert !ClimbTop.above(31) : "outside the pass the game climbs as always";
            ClimbTop.open();
            assert ClimbTop.above(5) && !ClimbTop.above(4) && !ClimbTop.above(-3);
            ClimbTop.close();
            assert !ClimbTop.above(31);
            ClimbTop.guard.on = false;
            ClimbTop.open();
            assert !ClimbTop.above(31) : "off";
        } finally { IsoPlayer.numPlayers = players; ClimbTop.guard.on = on; ClimbTop.close(); zombie.iso.IsoWorld.instance.currentCell = null; }
    }

    private static IsoChunk chunk(sun.misc.Unsafe u, int top) throws Exception {
        IsoChunk c = (IsoChunk) u.allocateInstance(IsoChunk.class);
        c.loaded = true;
        c.maxLevel = top;
        c.squares = new IsoGridSquare[top + 1][64];
        return c;
    }
}

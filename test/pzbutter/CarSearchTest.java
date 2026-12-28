package pzbutter;

import java.util.Random;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;

/** carSearchFast: the same squares as the game's own lookup, over piece borders, holes, missing levels and the map's edge. */
final class CarSearchTest {
    static void run() throws Exception {
        byte[] b = CarSearch.Weave.rewrite(FastTest.bytes("zombie/vehicles/BaseVehicle.class"), CarSearchTest.class.getClassLoader());
        ZombieMemoTest.verified(b);
        assert XmlShareTest.count(b, "pzbutter/CarSearch", "at") == 1 && XmlShareTest.count(b, "pzbutter/CarSearch", "begin") == 1;

        var u = ModScanTest.unsafe();
        IsoCell cell = (IsoCell) u.allocateInstance(IsoCell.class);
        IsoChunkMap map = (IsoChunkMap) u.allocateInstance(IsoChunkMap.class);
        int w = IsoChunkMap.chunkGridWidth;
        IsoChunk[] chunks = new IsoChunk[w * w];
        Random r = new Random(7);
        for (int i = 0; i < chunks.length; i++) {
            if (r.nextInt(6) == 0) continue;
            IsoChunk c = chunks[i] = (IsoChunk) u.allocateInstance(IsoChunk.class);
            c.loaded = r.nextInt(6) != 0;
            c.maxLevel = r.nextInt(3);
            c.squares = new IsoGridSquare[c.maxLevel + 1][64];
            for (var level : c.squares) for (int s = 0; s < 64; s++) if (r.nextInt(4) != 0) level[s] = (IsoGridSquare) u.allocateInstance(IsoGridSquare.class);
        }
        Game.poke(IsoChunkMap.class, "chunksSwapA", map, chunks);
        Game.poke(IsoChunkMap.class, "chunksSwapB", map, chunks);
        map.worldX = map.worldY = w / 2;
        Game.poke(IsoCell.class, "chunkMap", cell, new IsoChunkMap[] {map, null, null, null});
        int players = IsoPlayer.numPlayers;
        boolean on = CarSearch.guard.on;
        try {
            IsoPlayer.numPlayers = 1;
            CarSearch.guard.on = true;
            int found = 0;
            for (int i = 0; i < 2_000; i++) {
                double x = r.nextDouble() * (w * 8 + 16) - 8, y = r.nextDouble() * (w * 8 + 16) - 8, z = r.nextInt(5) - 1;
                CarSearch.begin();
                for (int yy = -4; yy < 4; yy++) for (int xx = -4; xx < 4; xx++) {
                    IsoGridSquare want = cell.getGridSquare(x + xx, y + yy, z);
                    assert CarSearch.at(cell, x + xx, y + yy, z) == want : x + xx + " " + (y + yy) + " " + z;
                    if (want != null) found++;
                }
            }
            assert found > 20_000 : found;
        } finally { IsoPlayer.numPlayers = players; CarSearch.guard.on = on; CarSearch.begin(); }
    }
}

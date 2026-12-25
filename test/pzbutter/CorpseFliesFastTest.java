package pzbutter;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;
import zombie.SandboxOptions;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.CorpseCount;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;

/** corpseFliesCap: the corpse count around a chunk and the square the flies buzz at are the game's own, on random maps with holes, levels and unloaded chunks. */
final class CorpseFliesFastTest {
    private static final int W = 7;

    /** The sandbox options read files of the game when they are first used. */
    static void sandboxOptions() throws Exception {
        var files = zombie.ZomboidFileSystem.instance;
        var media = (zombie.ZomboidFileSystem.PZFolder) Game.peek(zombie.ZomboidFileSystem.class, "workdir", files);
        var game = new java.io.File(System.getProperty("pz.game", System.getenv("PZ_GAME")), "media").getCanonicalFile();
        var set = new java.util.ArrayList<zombie.ZomboidFileSystem.PZFolder>();   // unset again below: the next test loads files from other folders
        if (media.canonicalFile == null) { media.set(game); set.add(media); }
        if (files.base.canonicalFile == null) { files.base.set(game.getParentFile()); set.add(files.base); }
        if (zombie.Lua.LuaManager.thread == null) {
            zombie.Lua.LuaManager.env = zombie.Lua.LuaManager.platform.newTable();
            zombie.Lua.LuaManager.thread = new se.krka.kahlua.vm.KahluaThread(zombie.Lua.LuaManager.platform, zombie.Lua.LuaManager.env);
        }
        try { SandboxOptions.instance.zombieHealthImpact.getValue(); } finally {
            for (var folder : set) { folder.absoluteFile = folder.canonicalFile = null; folder.canonicalUri = folder.lowercaseUri = null; }
        }
    }

    static void run() throws Exception {
        rewritesApply();
        // the counts are package-private in the game: the start of the game opens them
        var open = pzbutter.horde.HordeOpen.plan();
        var loader = new GameLoader((c, b) -> open.containsKey(c) ? pzbutter.horde.HordeOpen.widen(c, open.get(c), b, ClassLoader.getSystemClassLoader()) : b);
        var m = loader.loadClass(CorpseFliesFastTest.class.getName()).getDeclaredMethod("sameMaps");
        m.setAccessible(true);
        m.invoke(null);
    }

    static void sameMaps() throws Exception {
        sandboxOptions();
        IsoWorld world = IsoWorld.instance;
        IsoCell cell = world == null ? null : world.currentCell;
        int grid = IsoChunkMap.chunkGridWidth, tiles = IsoChunkMap.chunkWidthInTiles, players = IsoPlayer.numPlayers;
        var impact = SandboxOptions.instance.zombieHealthImpact;
        boolean was = impact.getValue();
        try {
            long seed = System.nanoTime();
            Random r = new Random(seed);
            for (int round = 0; round < 40; round++) sameAsTheGame(r, seed);
            check(counted > 200 && scanned > 200 && buzzing > 200, "the maps were not empty: " + counted + " " + scanned + " " + buzzing);
        } finally {
            impact.setValue(was);
            IsoChunkMap.chunkGridWidth = grid;
            IsoChunkMap.chunkWidthInTiles = tiles;
            IsoPlayer.numPlayers = players;
            IsoWorld.instance = world;
            if (world != null) world.currentCell = cell;
        }
        System.out.println("CorpseFliesFastTest ok");
    }

    private static void rewritesApply() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] count = CorpseFliesFast.rewriteCorpseCount(FastTest.bytes(CorpseFliesFast.CORPSE_COUNT + ".class"), l), flies = CorpseFliesFast.rewriteFliesLevel(FastTest.bytes(CorpseFliesFast.FLIES_LEVEL + ".class"), l);
        check(count != null && FastTransform.verifyError(count, l) == null, "CorpseCount verifies");
        check(flies != null && FastTransform.verifyError(flies, l) == null, "FliesSound's level data verifies");
        byte[] other = FastTest.bytes("zombie/GameWindow.class");
        check(CorpseFliesFast.rewriteCorpseCount(other, l) == null && CorpseFliesFast.rewriteFliesLevel(other, l) == null, "another class");
    }

    private static int counted, scanned, buzzing;

    private static void sameAsTheGame(Random r, long seed) throws Exception {
        var u = ModScanTest.unsafe();
        IsoBuilding[] buildings = {null, (IsoBuilding) u.allocateInstance(IsoBuilding.class), (IsoBuilding) u.allocateInstance(IsoBuilding.class)};
        world(r, buildings);
        Class<?> level = Class.forName("zombie.FliesSound$ChunkLevelData");
        Object flies = u.allocateInstance(level);
        Method calc = level.getDeclaredMethod("calcSoundPos", int.class, int.class, int.class, IsoBuilding.class);
        calc.setAccessible(true);
        int max = CorpseCount.maxCorpseCount;
        for (int cy = -1; cy <= W; cy++) for (int cx = -1; cx <= W; cx++) for (int z = -1; z <= 3; z++) for (IsoBuilding b : buildings) {
            String where = "seed " + seed + " chunk " + cx + "," + cy + " level " + z + (b == null ? " outside" : " inside");
            int corpses = 0;
            for (boolean zombies : new boolean[] {false, true}) {
                SandboxOptions.instance.zombieHealthImpact.setValue(zombies);
                int want = CorpseCount.instance.getCorpseCount(cx, cy, z, b), got = CorpseFliesFast.getCorpseCount(cx, cy, z, b);   // both stop once they reach the cap; how far over it they end up is up to the order
                check(want == got || want >= max && got >= max, where + (zombies ? " with zombies" : "") + ": the game counts " + want + ", ours " + got);
                if (!zombies) { corpses = want; if (want > 0) counted++; }
                else if (want > corpses) scanned++;
            }
            Object want = calc.invoke(flies, cx, cy, z, b);
            check(want == CorpseFliesFast.calcSoundPos(cx, cy, z, b), where + ": another square for the flies");
            if (want != null) buzzing++;
        }
    }

    /** W x W chunks from 0, 0 with one to three levels; a tenth is missing, a tenth not loaded yet. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void world(Random r, IsoBuilding[] buildings) throws Exception {
        var u = ModScanTest.unsafe();
        IsoRoom[] rooms = new IsoRoom[buildings.length];
        for (int i = 1; i < rooms.length; i++) { rooms[i] = (IsoRoom) u.allocateInstance(IsoRoom.class); rooms[i].building = buildings[i]; }
        IsoChunk[] chunks = new IsoChunk[W * W];
        for (int c = 0; c < chunks.length; c++) {
            int kind = r.nextInt(10);
            if (kind == 0) continue;
            IsoChunk k = chunks[c] = (IsoChunk) u.allocateInstance(IsoChunk.class);
            k.loaded = kind != 1;
            k.wx = c % W;
            k.wy = c / W;
            k.minLevel = r.nextInt(2) - 1;
            k.maxLevel = k.minLevel + r.nextInt(3);
            int levels = k.maxLevel - k.minLevel + 1;
            k.squares = new IsoGridSquare[levels][64];
            IsoChunkLevel[] data = new IsoChunkLevel[levels];
            for (int z = 0; z < levels; z++) {
                data[z] = (IsoChunkLevel) u.allocateInstance(IsoChunkLevel.class);
                if (r.nextInt(3) != 0) {
                    var corpses = (CorpseCount.ChunkLevelData) u.allocateInstance(CorpseCount.ChunkLevelData.class);
                    Game.poke(CorpseCount.ChunkLevelData.class, "corpseCount", corpses, r.nextInt(4));
                    if (r.nextBoolean()) {
                        var inside = new HashMap<IsoBuilding, Integer>();
                        for (int i = 1; i < buildings.length; i++) if (r.nextBoolean()) inside.put(buildings[i], r.nextInt(5));
                        Game.poke(CorpseCount.ChunkLevelData.class, "buildingCorpseCount", corpses, inside);
                    }
                    data[z].corpseCount = corpses;
                }
                for (int i = 0; i < 64; i++) {
                    if (r.nextInt(5) == 0) continue;
                    IsoGridSquare s = k.squares[z][i] = (IsoGridSquare) u.allocateInstance(IsoGridSquare.class);
                    s.x = k.wx * 8 + i % 8;
                    s.y = k.wy * 8 + i / 8;
                    s.z = k.minLevel + z;
                    s.room = rooms[r.nextInt(rooms.length)];
                    ArrayList moving = new ArrayList(), still = new ArrayList();
                    if (r.nextInt(60) == 0) moving.add(u.allocateInstance(IsoZombie.class));
                    if (r.nextInt(12) == 0) still.add(null);   // only asked whether it is empty
                    Game.poke(IsoGridSquare.class, "movingObjects", s, moving);
                    Game.poke(IsoGridSquare.class, "staticMovingObjects", s, still);
                }
            }
            Game.poke(IsoChunk.class, "levels", k, data);
            if (r.nextInt(8) != 0) {
                k.corpseCount = (CorpseCount.ChunkData) u.allocateInstance(CorpseCount.ChunkData.class);
                Game.poke(CorpseCount.ChunkData.class, "chunk", k.corpseCount, k);
            }
        }
        IsoChunkMap map = (IsoChunkMap) u.allocateInstance(IsoChunkMap.class);
        for (String n : new String[] {"chunksSwapA", "chunksSwapB"}) Game.poke(IsoChunkMap.class, n, map, chunks);
        Game.poke(IsoChunkMap.class, "xMinTiles", map, 0);
        Game.poke(IsoChunkMap.class, "yMinTiles", map, 0);
        IsoChunkMap.chunkGridWidth = W;
        IsoChunkMap.chunkWidthInTiles = W * 8;
        IsoPlayer.numPlayers = 1;
        IsoCell cell = (IsoCell) u.allocateInstance(IsoCell.class);
        Game.poke(IsoCell.class, "chunkMap", cell, new IsoChunkMap[] {map, map, map, map});
        if (IsoWorld.instance == null) IsoWorld.instance = (IsoWorld) u.allocateInstance(IsoWorld.class);
        IsoWorld.instance.currentCell = cell;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("corpseFlies: " + what); }
}

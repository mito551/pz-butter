package pzbutter;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil.TestResults;

/** lightVisionOnce (SPEC 1118): inside updateChunk every answer given is the one the game's own testVisionAdjacent gives on the same map. */
final class LightTest {

    static void run() throws Exception {
        boolean wasOn = LightingPatches.guard.on;
        IsoWorld world = IsoWorld.instance;
        IsoCell cell = world == null ? null : world.currentCell;
        int width = IsoChunkMap.chunkGridWidth, tiles = IsoChunkMap.chunkWidthInTiles, players = IsoPlayer.numPlayers;
        LightingPatches.guard.on = true;
        try {
            sameAnswersAsTheGame();
            onlyInsideTheUpdate();
        } finally {
            LightingPatches.guard.on = wasOn;
            IsoWorld.instance = world;
            if (world != null) world.currentCell = cell;
            IsoChunkMap.chunkGridWidth = width;
            IsoChunkMap.chunkWidthInTiles = tiles;
            IsoPlayer.numPlayers = players;
        }
        guardBypass();
        settingsTemplate();
    }

    private static void ok(String what, boolean cond) {
        if (!cond) {
            throw new AssertionError(what);
        }
    }

    private static final int W = 3, T = W * 8;

    private static void set(Class<?> c, Object o, String name, Object v) throws Exception {
        var f = c.getDeclaredField(name);
        var u = ModScanTest.unsafe();
        if (v instanceof Integer i) u.putInt(o, u.objectFieldOffset(f), i);
        else if (v instanceof Boolean b) u.putBoolean(o, u.objectFieldOffset(f), b);
        else u.putObject(o, u.objectFieldOffset(f), v);
    }

    private static IsoGridSquare square(int x, int y, int z) throws Exception {
        IsoGridSquare s = (IsoGridSquare) ModScanTest.unsafe().allocateInstance(IsoGridSquare.class);
        s.x = x; s.y = y; s.z = z;
        set(IsoGridSquare.class, s, "specialObjects", new java.util.ArrayList<Object>());
        return s;
    }

    /** 3 x 3 chunks of two levels, the first at world chunk 0, 0; holes, blocked directions and special objects by chance. */
    private static IsoGridSquare[][] map(java.util.Random r, int holes, int walls, int specials) throws Exception {
        var u = ModScanTest.unsafe();
        IsoGridSquare[][] all = new IsoGridSquare[2][T * T];
        IsoChunk[] chunks = new IsoChunk[W * W];
        for (int c = 0; c < chunks.length; c++) {
            IsoChunk k = chunks[c] = (IsoChunk) u.allocateInstance(IsoChunk.class);
            k.loaded = c != 0;
            k.wx = c % W; k.wy = c / W; k.minLevel = 0; k.maxLevel = 1;
            k.squares = new IsoGridSquare[2][64];
            for (int z = 0; z < 2; z++) for (int i = 0; i < 64; i++) {
                if (r.nextInt(100) < holes) continue;
                IsoGridSquare s = k.squares[z][i] = square(k.wx * 8 + i % 8, k.wy * 8 + i / 8, z);
                if (r.nextInt(100) < walls) s.visionMatrix = r.nextInt();
                if (r.nextInt(100) < specials) s.getSpecialObjects().add(new IsoObject((IsoCell) null));
                all[z][s.y * T + s.x] = s;
            }
        }
        IsoChunkMap m = (IsoChunkMap) u.allocateInstance(IsoChunkMap.class);
        for (String n : new String[] {"chunksSwapA", "chunksSwapB"}) set(IsoChunkMap.class, m, n, chunks);
        set(IsoChunkMap.class, m, "xMinTiles", 0);
        set(IsoChunkMap.class, m, "yMinTiles", 0);
        IsoChunkMap.chunkGridWidth = W;
        IsoChunkMap.chunkWidthInTiles = T;
        IsoPlayer.numPlayers = 1;
        IsoCell cell = (IsoCell) u.allocateInstance(IsoCell.class);
        set(IsoCell.class, cell, "chunkMap", new IsoChunkMap[] {m, m, m, m});
        if (IsoWorld.instance == null) IsoWorld.instance = (IsoWorld) u.allocateInstance(IsoWorld.class);
        IsoWorld.instance.currentCell = cell;
        return all;
    }

    /** Chunk 0 is not loaded: the game does not find its squares. */
    private static boolean special(IsoGridSquare[] level, int x, int y) {
        IsoGridSquare s = level[y * T + x];
        return s != null && !(x < 8 && y < 8) && !s.getSpecialObjects().isEmpty();
    }

    private static void sameAnswersAsTheGame() throws Exception {
        java.util.Random r = new java.util.Random(7);
        int given = 0, left = 0, blocked = 0;
        for (int round = 0; round < 60; round++) {
            IsoGridSquare[][] all = map(r, round % 3 * 10, r.nextInt(100), round % 4 * 4);
            LightingPatches.windowBegin(1, 1);
            for (int z = 0; z < 2; z++) for (int y = 7; y < 17; y++) for (int x = 7; x < 17; x++) {
                IsoGridSquare s = all[z][y * T + x];
                if (s == null) continue;
                for (int d = 0; d < 9; d++) for (int corners = 0; corners < 2; corners++) for (int dz = -1; dz < 2; dz++) {
                    int dx = d % 3 - 1, dy = d / 3 - 1;
                    TestResults ours = LightingPatches.answer(s, dx, dy, dz, corners == 1);
                    if (dz != 0) { ok("another level is the game's", ours == null); continue; }
                    boolean diagonal = corners == 1 && dx != 0 && dy != 0;
                    if (special(all[z], x, y) || special(all[z], x + dx, y + dy) || diagonal && (special(all[z], x + dx, y) || special(all[z], x, y + dy)))
                        ok("a door or window on the way: the game's", ours == null);
                    if (ours == null) { left++; continue; }
                    given++;
                    if (ours == TestResults.Blocked) blocked++;
                    for (boolean doors : new boolean[] {false, true})
                        ok("round " + round + " " + x + "," + y + "," + z + " to " + dx + "," + dy + " corners " + corners + ": " + ours, s.testVisionAdjacent(dx, dy, 0, corners == 1, doors) == ours);
                }
            }
            LightingPatches.windowEnd();
        }
        ok("both answers seen: " + given + " given, " + blocked + " blocked, " + left + " left to the game", given > 50_000 && blocked > given / 10 && blocked < given && left > 1000);
        IsoGridSquare[][] open = map(r, 0, 20, 0);
        LightingPatches.windowBegin(1, 1);
        for (int i = 0; i < 64 * 9; i++) {
            IsoGridSquare s = open[0][(8 + i / 9 / 8) * T + 8 + i / 9 % 8];
            ok("open ground needs no question to the game", LightingPatches.answer(s, i % 9 % 3 - 1, i % 9 / 3 - 1, 0, true) != null);
        }
        LightingPatches.windowEnd();
    }

    private static void onlyInsideTheUpdate() throws Exception {
        IsoGridSquare s = map(new java.util.Random(1), 0, 0, 0)[0][10 * T + 10];
        ok("outside: the game's", LightingPatches.answer(s, 1, 0, 0, true) == null);
        LightingPatches.windowBegin(1, 1);
        ok("inside: answered", LightingPatches.answer(s, 1, 0, 0, true) == TestResults.Clear);
        ok("two steps away: the game's", LightingPatches.answer(s, 2, 0, 0, true) == null && LightingPatches.answer(s, 0, -2, 0, true) == null);
        ok("far from the chunk: the game's", LightingPatches.answer(square(2, 2, 0), 1, 0, 0, true) == null);
        TestResults[] other = {TestResults.Blocked};
        Thread t = new Thread(() -> { other[0] = LightingPatches.answer(s, 1, 0, 0, true); LightingPatches.windowBegin(0, 0); LightingPatches.windowEnd(); });
        t.start(); t.join();
        ok("another thread gets nothing and ends nothing", other[0] == null && LightingPatches.answer(s, 1, 0, 0, true) == TestResults.Clear);
        s.visionMatrix = -1;
        LightingPatches.windowBegin(1, 1);
        ok("the next update reads again", LightingPatches.answer(s, 1, 0, 0, true) == TestResults.Blocked);
        LightingPatches.windowEnd();
        ok("closed", LightingPatches.answer(s, 1, 0, 0, true) == null);
        LightingPatches.windowEnd();
    }

    // ---- guard off (template default): the windows do not open ----
    private static void guardBypass() throws Exception {
        SelfTest.load("enabled=true\n");
        LightingPatches.guard.arm();
        ok("template default off", !LightingPatches.guard.on);

        LightingPatches.windowBegin(0, 0);
        ok("switched off: nothing opens", LightingPatches.answer(square(1, 1, 0), 1, 0, 0, true) == null);
        LightingPatches.windowEnd();
    }

    private static void settingsTemplate() throws Exception {
        SelfTest.load("enabled=true\nlightVisionOnce=true\n");
        LightingPatches.guard.arm();
        ok("template on", LightingPatches.guard.on);
        SelfTest.load("enabled=true\n");
        LightingPatches.guard.arm();
        ok("reload back to off", !LightingPatches.guard.on);
    }

    private LightTest() {
    }
}

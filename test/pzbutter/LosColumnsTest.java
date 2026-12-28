package pzbutter;

/** serverLosFast: the LOS thread's one lookup goes through LosColumns, once, and the class verifies. */
public final class LosColumnsTest {
    private LosColumnsTest() {}

    public static void run() throws Exception {
        ClassLoader cl = LosColumnsTest.class.getClassLoader();
        byte[] out = LosColumns.rewrite(cl.getResourceAsStream(LosColumns.CLS + ".class").readAllBytes(), cl);
        assert out != null;
        var cf = FastTransform.classFile(cl);
        assert cf.verify(out).isEmpty() : cf.verify(out).toString();
        int at = 0, begin = 0, emptied = 0, stock = 0;
        for (var m : cf.parse(out).methods()) if (m.code().isPresent()) for (var e : m.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
            if (i.owner().asInternalName().equals("pzbutter/LosColumns")) { if (i.name().equalsString("at")) at++; else if (i.name().equalsString("begin")) begin++; else emptied++; }
            if (i.owner().asInternalName().equals("zombie/network/ServerMap") && i.name().equalsString("getGridSquare")) stock++;
        }
        assert at == 1 && begin == 1 && emptied == 1 && stock == 0 : at + " " + begin + " " + emptied + " " + stock;

        boolean on = LosColumns.guard.on;
        var ppd = zombie.iso.LosUtil.cachedresults[0];
        ppd.checkSize();
        try {
            for (byte[][] c : ppd.cachedresults) for (byte[] r : c) java.util.Arrays.fill(r, (byte) 3);
            LosColumns.guard.on = false;
            assert LosColumns.emptied() == zombie.iso.LosUtil.sizeX && ppd.cachedresults[7][7][7] == 3 : "off: the game's own loop";
            LosColumns.guard.on = true;
            assert LosColumns.emptied() == 0;
            for (byte[][] c : ppd.cachedresults) for (byte[] r : c) for (byte v : r) assert v == 0;
        } finally { LosColumns.guard.on = on; for (byte[][] c : ppd.cachedresults) for (byte[] r : c) java.util.Arrays.fill(r, (byte) 0); }
        squaresAsTheServer();
    }

    /** A random map of server areas with holes, unfinished areas and pieces of different height: the squares ServerMap.getGridSquare answers. */
    private static void squaresAsTheServer() throws Exception {
        var u = ModScanTest.unsafe();
        var world = zombie.iso.IsoWorld.instance;
        var meta = (zombie.iso.IsoMetaGrid) u.allocateInstance(zombie.iso.IsoMetaGrid.class);
        meta.minX = 2; meta.maxX = 3; meta.minY = 1; meta.maxY = 1;   // 8 x 4 areas of 64 x 64
        var map = (zombie.network.ServerMap) u.allocateInstance(zombie.network.ServerMap.class);
        Game.poke(zombie.network.ServerMap.class, "grid", map, meta);
        Game.poke(zombie.network.ServerMap.class, "width", map, 8);
        Game.poke(zombie.network.ServerMap.class, "height", map, 4);
        map.cellMap = new zombie.network.ServerMap.ServerCell[32];
        var r = new java.util.Random(9);
        for (int i = 0; i < 32; i++) {
            if (r.nextInt(6) == 0) continue;
            var cell = map.cellMap[i] = (zombie.network.ServerMap.ServerCell) u.allocateInstance(zombie.network.ServerMap.ServerCell.class);
            cell.isLoaded = r.nextInt(6) != 0;
            Game.poke(zombie.network.ServerMap.ServerCell.class, "chunks", cell, new zombie.iso.IsoChunk[8][8]);
            for (var column : cell.chunks) for (int k = 0; k < 8; k++) {
                if (r.nextInt(8) == 0) continue;
                var c = column[k] = (zombie.iso.IsoChunk) u.allocateInstance(zombie.iso.IsoChunk.class);
                c.minLevel = -r.nextInt(2);
                c.maxLevel = r.nextInt(3);
                c.squares = new zombie.iso.IsoGridSquare[c.maxLevel - c.minLevel + 1][64];
                for (var level : c.squares) for (int q = 0; q < 64; q++) if (r.nextInt(4) != 0) level[q] = (zombie.iso.IsoGridSquare) u.allocateInstance(zombie.iso.IsoGridSquare.class);
            }
        }
        Object was = Game.peek(zombie.iso.IsoWorld.class, "metaGrid", world);
        boolean on = LosColumns.guard.on;
        int found = 0, none = 0;
        try {
            Game.poke(zombie.iso.IsoWorld.class, "metaGrid", world, meta);
            LosColumns.guard.on = true;
            for (int player = 0; player < 8; player++) {
                int px = 512 + r.nextInt(512), py = 256 + r.nextInt(256), pz = r.nextInt(3);
                LosColumns.begin();
                for (int x = px - 48; x < px + 48; x++) for (int y = py - 48; y < py + 48; y++) for (int z = pz - 8; z < pz + 8; z++) {
                    var want = map.getGridSquare(x, y, z);
                    assert LosColumns.at(map, x, y, z) == want : x + "," + y + "," + z;
                    if (want == null) none++; else found++;
                }
            }
        } finally {
            LosColumns.guard.on = on;
            LosColumns.begin();
            Game.poke(zombie.iso.IsoWorld.class, "metaGrid", world, was);
        }
        assert found > 20_000 && none > 20_000 : found + " " + none;
    }
}

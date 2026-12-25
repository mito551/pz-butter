package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.BuildingDef;
import zombie.iso.IsoMetaCell;
import zombie.iso.IsoMetaChunk;
import zombie.iso.IsoMetaGrid;
import zombie.iso.RoomDef;

/** MetaBuildingsFast: the same buildings in the same order as IsoMetaGrid.getBuildingsIntersecting, on random maps and rectangles. */
final class MetaBuildingsFastTest {
    static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = MetaBuildingsFast.rewrite(FastTest.bytes(MetaBuildingsFast.META_GRID + ".class"), l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        check(MetaBuildingsFast.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        NetTest.initRandomizer();   // a building draws its key number
        long seed = System.nanoTime();
        Random r = new Random(seed);
        int found = 0, many = 0;
        for (int map = 0; map < 40; map++) {
            List<BuildingDef> all = new ArrayList<>();
            IsoMetaGrid grid = map(r, all);
            for (int q = 0; q < 150; q++) {
                int x = grid.minX * 256 - 60 + r.nextInt(700), y = grid.minY * 256 - 60 + r.nextInt(700), w = size(r), h = size(r);
                boolean outside = r.nextBoolean();
                ArrayList<BuildingDef> want = new ArrayList<>(), got = new ArrayList<>();
                for (int i = r.nextInt(3) == 0 ? r.nextInt(14) : 0; i > 0 && !all.isEmpty(); i--) want.add(all.get(r.nextInt(all.size())));   // callers add to a list they already have
                got.addAll(want);
                int had = want.size();
                grid.getBuildingsIntersecting(x, y, w, h, outside, want);   // this JVM runs the unwoven class: the game's own answer
                MetaBuildingsFast.getBuildingsIntersecting(grid, x, y, w, h, outside, got);
                check(want.equals(got), "seed " + seed + " map " + map + " rectangle " + x + "," + y + " " + w + "x" + h + " outside " + outside + ": " + (want.size() - had) + " buildings, ours " + (got.size() - had));
                found += want.size() - had;
                if (want.size() > 8) many++;
            }
        }
        check(found > 2000 && many > 100, "the maps were not empty: " + found + " found, " + many + " long lists");
        System.out.println("MetaBuildingsFastTest ok");
    }

    private static int size(Random r) { return switch (r.nextInt(5)) { case 0 -> 0; case 1 -> 1 + r.nextInt(8); case 2 -> 8 * r.nextInt(12); case 3 -> 300 + r.nextInt(400); default -> r.nextInt(90); }; }

    private static IsoMetaGrid map(Random r, List<BuildingDef> all) throws Exception {
        IsoMetaGrid g = (IsoMetaGrid) ModScanTest.unsafe().allocateInstance(IsoMetaGrid.class);
        int cw = 1 + r.nextInt(3), ch = 1 + r.nextInt(3);
        g.minX = r.nextInt(5) - 2;
        g.minY = r.nextInt(5) - 2;
        g.maxX = g.minX + cw - 1;
        g.maxY = g.minY + ch - 1;
        IsoMetaCell[][] cells = new IsoMetaCell[cw][ch];
        IsoMetaChunk[][][] chunks = new IsoMetaChunk[cw][ch][];
        for (int x = 0; x < cw; x++) for (int y = 0; y < ch; y++) {
            if (r.nextInt(7) == 0) continue;   // a cell without a map
            cells[x][y] = new IsoMetaCell(g.minX + x, g.minY + y);
            chunks[x][y] = (IsoMetaChunk[]) Game.peek(IsoMetaCell.class, "chunkMap", cells[x][y]);
        }
        Game.poke(IsoMetaGrid.class, "grid", g, cells);
        Game.poke(IsoMetaGrid.class, "width", g, cw);
        Game.poke(IsoMetaGrid.class, "height", g, ch);
        for (int b = 20 + r.nextInt(120); b > 0; b--) {
            BuildingDef d = new BuildingDef();
            all.add(d);
            int bx = r.nextInt(cw * 256 - 60), by = r.nextInt(ch * 256 - 60);
            for (int n = 1 + r.nextInt(4); n > 0; n--) {
                RoomDef room = new RoomDef(b * 10L + n, r.nextInt(5) == 0 ? "emptyoutside" : "kitchen");
                room.building = d;
                if (r.nextInt(6) != 0) d.getRooms().add(room);
                int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 0};
                for (int k = 1 + r.nextInt(3); k > 0; k--) {
                    int rx = bx + r.nextInt(40), ry = by + r.nextInt(40), rw = 1 + r.nextInt(18), rh = 1 + r.nextInt(18);
                    room.rects.add(new RoomDef.RoomRect(g.minX * 256 + rx, g.minY * 256 + ry, rw, rh));
                    box[0] = Math.min(box[0], rx); box[1] = Math.min(box[1], ry); box[2] = Math.max(box[2], rx + rw); box[3] = Math.max(box[3], ry + rh);
                }
                room.CalculateBounds();
                for (int cy = box[1] / 8; cy <= (box[3] - 1) / 8; cy++) for (int cx = box[0] / 8; cx <= (box[2] - 1) / 8; cx++) {
                    IsoMetaChunk[] cell = chunks[cx / 32][cy / 32];
                    if (cell == null) continue;
                    int i = cy % 32 * 32 + cx % 32;
                    if (cell[i] == null) cell[i] = new IsoMetaChunk();
                    cell[i].addRoom(room);
                }
            }
        }
        return g;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("metaBuildings: " + what); }
}

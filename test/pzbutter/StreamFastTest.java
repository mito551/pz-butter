package pzbutter;

import java.util.ArrayList;
import java.util.List;

final class StreamFastTest {
    private StreamFastTest() {}

    static void run() throws Exception {
        canPlaceSameAsStock();
        canPlaceThreadSafe();
        canPlaceRewrite();
        zoneEdgeSameAsStock();
        zoneEdgeRewrite();
        kidsMemoSameAnswer();
        kidsMemoClearedAtEnd();
        kidsMemoOtherThreadStock();
        kidsMemoEndOnThrow();
        voronoiBitIdentical();
        voronoiUnknownTypeStock();
        voronoiRewrite();
        handOffSizedBySquares();
        gridWidthAutoOdd();
        gridWidthStockZero();
        shiftZeroGround();
        shiftCap25over19();
        gridRewrites();
        handoffGateRewrite();
        handoffSlackOnlyWhenCapped();
    }

    static void handoffGateRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = StreamRewrites.handoffGate(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        assert StreamRewrites.handoffGate(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void handoffSlackOnlyWhenCapped() {
        ChunkSlack.on = true;
        assert ChunkSlack.thresholdFor(5) == 15 && ChunkSlack.thresholdFor(8) == 24 && ChunkSlack.thresholdFor(13) == 39 && ChunkSlack.thresholdFor(2) == 12 : "C-365: max(12, 3 x width)";
        ChunkSlack.backlog = 0;
        ChunkSlack.gridWidth = () -> 8;
        assert ChunkSlack.threshold() == 24;
        ChunkSlack.backlog = 24;
        SlackWork.uncapped();
        assert !ChunkSlack.slackNow(3) : "inert uncapped";
        SlackWork.run(Long.MAX_VALUE, 16_000_000L);   // records the cap
        assert SlackWork.active();
        var saved = ChunkSlack.ready;
        ChunkSlack.ready = () -> true;
        assert ChunkSlack.slackNow(3) : "capped, short queue, single player";
        ChunkSlack.ready = () -> false;
        assert !ChunkSlack.slackNow(3) : "multiplayer (or no handle) keeps stock";
        ChunkSlack.ready = () -> true;
        assert !ChunkSlack.slackNow(24) : "a backlog at the threshold keeps the in-frame path";
        ChunkSlack.on = false;
        assert !ChunkSlack.slackNow(3);
        ChunkSlack.ready = saved;
        SlackWork.uncapped();
    }

    /** chunkHandoffSlackWork: a big chunk is predicted big, a small one small. */
    static void handOffSizedBySquares() {
        assert ChunkSlack.QUEUE != null : "the queue inside the game's capped queue";
        var s = new ChunkSlack.Sizes();
        s.learn(1_500_000L, 0);
        assert s.estimate(500) == 1_500_000L : "nothing sized yet: the whole estimate";
        for (int i = 0; i < 60; i++) { s.learn(2_000_000L, 200); s.learn(20_000_000L, 2000); }   // 10 us a square, either size
        long small = s.estimate(200), big = s.estimate(2000), mean = 11_000_000L;
        assert Math.abs(small - (2_000_000L + mean) / 2) < 1_500_000L && Math.abs(big - (20_000_000L + mean) / 2) < 1_500_000L : small + " " + big;
        assert big > 2 * small && s.estimate(0) >= big / 2 : "no squares known: the whole estimate";
    }

    static void gridWidthAutoOdd() {
        for (int w : new int[] {1280, 1920, 2560, 3840}) for (int h : new int[] {720, 1080, 1440, 2160}) for (float z : new float[] {1f, 1.5f, 2.5f}) {
            int g = StreamFast.gridWidth("auto", 19, w, h, z);
            assert g % 2 == 1 && g >= 19 && g <= StreamFast.MAX_GRID : g;
        }
        // the smallest odd width that covers the screen's diamond wherever the player stands in the centre chunk
        for (int[] scr : new int[][] {{1920, 1080}, {2560, 1440}, {3840, 2160}, {5120, 2160}})
            for (float zoom : new float[] {1f, 2f, 2.5f}) {
                int g = StreamFast.gridWidth("auto", 5, scr[0], scr[1], zoom);
                assert covers(g, scr[0], scr[1], zoom) : g + " at " + scr[0] + " " + zoom;
                assert g == 5 || !covers(g - 2, scr[0], scr[1], zoom) : "no wider than needed: " + g + " at " + scr[0] + " " + zoom;
            }
        assert StreamFast.gridWidth("auto", 19, 1920, 1080, 2.5f) == 19 && StreamFast.gridWidth("auto", 19, 3840, 2160, 2.5f) == 21 : "never below stock";
        assert StreamFast.gridWidth("24", 19, 1920, 1080, 1f) == 25 && StreamFast.gridWidth("25", 19, 1920, 1080, 1f) == 25;
        assert StreamFast.gridWidth("9", 19, 1920, 1080, 1f) == 9 && StreamFast.gridWidth("2", 19, 1920, 1080, 1f) == 5 && StreamFast.gridWidth("99", 19, 1920, 1080, 1f) == 41 : "a number may go below stock, 5 to 41";
    }

    /** Brute force: every screen corner lies inside the grid on both tile axes, for every tile the player can stand on in the centre chunk. */
    static boolean covers(int width, int screenW, int screenH, float zoom) {
        for (int at = 0; at <= 8; at++)
            for (int sx : new int[] {-screenW / 2, screenW / 2})
                for (int sy : new int[] {-screenH / 2, screenH / 2})
                    for (double tile : new double[] {(sx + 2.0 * sy) * zoom / 128, (2.0 * sy - sx) * zoom / 128})
                        if (tile < -(width / 2 * 8 + at) - 1e-9 || tile > width / 2 * 8 + 8 - at + 1e-9) return false;
        return true;
    }

    static void gridWidthStockZero() {
        assert StreamFast.gridWidth("0", 19, 1920, 1080, 2.5f) == 19 && StreamFast.gridWidth("junk", 19, 1920, 1080, 2.5f) == 19 && StreamFast.gridWidth(null, 17, 1, 1, 1f) == 17 && StreamFast.gridWidth("-4", 19, 1, 1, 1f) == 19;
    }

    static void shiftZeroGround() {
        for (int z : new int[] {-3, 0}) assert StreamFast.heightShiftTiles(z, 25, 19) == 0;
        assert StreamFast.heightShiftTiles(3, 19, 19) == 0 && StreamFast.heightShiftTiles(3, 25, 0) == 0 : "no shift without a wider grid";
        assert StreamFast.heightShiftTiles(1, 25, 19) == 3 && StreamFast.heightShiftTiles(2, 25, 19) == 6;
    }

    static void shiftCap25over19() {
        assert StreamFast.heightShiftTiles(8, 25, 19) == 24 && StreamFast.heightShiftTiles(9, 25, 19) == 24 && StreamFast.heightShiftTiles(30, 25, 19) == 24;
        assert StreamFast.heightShiftTiles(30, 27, 19) == 32;
    }

    static void gridRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = StreamRewrites.gridWidth(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = StreamRewrites.followView(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        assert StreamRewrites.gridWidth(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && StreamRewrites.followView(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void voronoiBitIdentical() {
        var types = zombie.iso.worldgen.zombie.ClosestSelectionType.values();
        var r = new java.util.Random(9);
        int cells = 0;
        for (var type : types) for (int points : new int[] {1, 2, 3, 5, 8}) for (double scale : new double[] {0.7, 1, 3.5, 10, 64, 300}) {
            long seed = r.nextLong();
            var stock = new zombie.iso.worldgen.zombie.ZombieVoronoi(seed, points, type, scale, 0.5);
            for (int c = 0; c < 6; c++) {
                int cx = r.nextInt(80) - 20, cy = r.nextInt(80) - 20;
                double[] want = stock.evaluateCellNoise(cx, cy), got = StreamFast.cellNoise(seed, points, type, scale, cx, cy);
                assert got != null && want.length == got.length;
                for (int i = 0; i < want.length; i++) assert Double.doubleToLongBits(want[i]) == Double.doubleToLongBits(got[i]) : type + " p" + points + " s" + scale + " cell " + cx + "," + cy + " i" + i + " " + want[i] + " " + got[i];
                cells++;
            }
        }
        assert cells >= 500 : cells;
    }

    static void voronoiUnknownTypeStock() {
        assert StreamFast.cellNoise(1L, 3, (zombie.iso.worldgen.zombie.ClosestSelection) (x, y, l) -> 0.0, 10, 0, 0) == null : "a custom selection runs stock";
        assert StreamFast.cellNoise(1L, 0, zombie.iso.worldgen.zombie.ClosestSelectionType.FIRST, 10, 0, 0) == null : "no points: stock (and its error)";
        assert StreamFast.cellNoise(1L, 3, zombie.iso.worldgen.zombie.ClosestSelectionType.FIRST, 0, 0, 0) == null;
    }

    static void voronoiRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] tr = StreamRewrites.voronoi(FastTest.bytes(StreamRewrites.VORONOI + ".class"), cl);
        assert tr != null && ZombieMemoTest.verified(tr);
        assert StreamRewrites.voronoi(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void kidsMemoSameAnswer() {
        var room = new Object();
        assert StreamFast.kidsAnswer(room) == -1 : "outside a pass: stock";
        StreamFast.kidsBegin();
        assert StreamFast.kidsAnswer(room) == -1;
        StreamFast.kidsStore(room, true);
        assert StreamFast.kidsAnswer(room) == 1 && StreamFast.kidsAnswer(new Object()) == -1;
        StreamFast.kidsBegin();   // nested pass keeps the memo
        StreamFast.kidsEnd();
        assert StreamFast.kidsAnswer(room) == 1;
        StreamFast.kidsEnd();
    }

    static void kidsMemoClearedAtEnd() {
        var room = new Object();
        StreamFast.kidsBegin(); StreamFast.kidsStore(room, false); StreamFast.kidsEnd();
        assert StreamFast.kidsAnswer(room) == -1;
        StreamFast.kidsBegin();
        assert StreamFast.kidsAnswer(room) == -1 : "a new pass starts empty";
        StreamFast.kidsEnd();
        StreamFast.kidsEnd();   // an unmatched end is harmless
    }

    static void kidsMemoOtherThreadStock() throws Exception {
        var room = new Object();
        StreamFast.kidsBegin();
        StreamFast.kidsStore(room, true);
        int[] seen = {99};
        var t = new Thread(() -> { StreamFast.kidsBegin(); StreamFast.kidsStore(room, false); seen[0] = StreamFast.kidsAnswer(room); StreamFast.kidsEnd(); });
        t.start(); t.join();
        assert seen[0] == -1 : "another thread runs stock and cannot touch the memo: " + seen[0];
        assert StreamFast.kidsAnswer(room) == 1;
        StreamFast.kidsEnd();
    }

    static void kidsMemoEndOnThrow() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] tr = StreamRewrites.kidsPass(FastTest.bytes(StreamRewrites.RBTRASHED + ".class"), cl);
        assert tr != null && ZombieMemoTest.verified(tr);
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        var code = m.methods().stream().filter(x -> x.methodName().equalsString("randomizeBuilding")).findFirst().orElseThrow().code().orElseThrow();
        assert code.exceptionHandlers().size() == 1 : "kidsEnd also runs when trashHouse throws";
        byte[] rd = StreamRewrites.kidsRoom(FastTest.bytes(StreamRewrites.ROOMDEF + ".class"), cl);
        assert rd != null && ZombieMemoTest.verified(rd);
        assert StreamRewrites.kidsRoom(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    /** Zone's edge arithmetic (stock), from its bytecode: does the segment hit the edge p-q? */
    static boolean stockHit(float x0, float y0, float x1, float y1, float px, float py, float qx, float qy) {
        var v = new zombie.iso.Vector2();
        v.set(x1 - x0, y1 - y0);
        float len = v.getLength();
        v.normalize();
        float dx = v.x, dy = v.y;
        float ax = x0 - px, ay = y0 - py, bx = qx - px, by = qy - py;
        float inv = 1.0f / (by * dx - bx * dy);
        float t = (bx * ay - by * ax) * inv;
        if (t >= 0.0f && t <= len) {
            float u = (ay * dx - ax * dy) * inv;
            return u >= 0.0f && u <= 1.0f;
        }
        return false;
    }

    static void zoneEdgeSameAsStock() {
        var r = new java.util.Random(5);
        int pre = 0;
        for (int i = 0; i < 960_000; i++) {
            float s = r.nextBoolean() ? 300f : 8000f;   // chunk sides and zone edges at map scale, near and far
            float x0 = r.nextInt(12000), y0 = r.nextInt(12000), x1 = r.nextBoolean() ? x0 + 8 : x0, y1 = x1 == x0 ? y0 + 8 : y0;
            float px = x0 + (r.nextFloat() - 0.5f) * s, py = y0 + (r.nextFloat() - 0.5f) * s, qx = x0 + (r.nextFloat() - 0.5f) * s, qy = y0 + (r.nextFloat() - 0.5f) * s;
            boolean want = stockHit(x0, y0, x1, y1, px, py, qx, qy);
            boolean got = !StreamFast.edgeOutside(x0, y0, x1, y1, px, py, qx, qy) && stockHit(x0, y0, x1, y1, px, py, qx, qy);
            assert want == got : x0 + "," + y0 + " " + x1 + "," + y1 + " edge " + px + "," + py + " " + qx + "," + qy;
            if (StreamFast.edgeOutside(x0, y0, x1, y1, px, py, qx, qy)) pre++;
        }
        assert pre > 100_000 : "the prefilter skips real work: " + pre;
    }

    static void zoneEdgeRewrite() {
        byte[] orig = FastTest.bytes(StreamRewrites.ZONE + ".class");
        byte[] tr = StreamRewrites.zoneEdges(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr);
        assert StreamRewrites.zoneEdges(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** The stock loop of WorldGenUtils.canPlace, from its bytecode. */
    static boolean stockCanPlace(List<String> globs, String floor) {
        boolean r = false;
        for (String g : globs) {
            boolean positive = true;
            if (g.startsWith("!")) { positive = false; g = g.substring(1); }
            String s = "^" + g;
            s = s.replace(".", "\\.");
            s = s.replace("*", ".*");
            s = s.replace("?", ".?");
            if (floor.matches(s)) r = positive;
        }
        return r;
    }

    private static final String[] BITS = {"a", "b", "_", "/", ".", "*", "?", "!", "floors", "tiles", "x1", "-"};

    static List<String> globs(java.util.Random r) {
        List<String> l = new ArrayList<>();
        for (int n = r.nextInt(5); n > 0; n--) { StringBuilder sb = new StringBuilder(); for (int k = r.nextInt(6); k >= 0; k--) sb.append(BITS[r.nextInt(BITS.length)]); l.add(sb.toString()); }
        return l;
    }

    static void canPlaceSameAsStock() {
        var r = new java.util.Random(11);
        String[] floors = {"", "a", "ab", "floors_x1", "tiles/a.b", "a.b", "ab?", "_", "x1-a"};
        for (int i = 0; i < 20000; i++) {
            var g = globs(r);
            for (String f : floors) {
                String want, got;
                try { want = "" + stockCanPlace(g, f); } catch (Exception e) { want = e.getClass().getName(); }
                try { got = "" + StreamFast.canPlace(g, f); } catch (Exception e) { got = e.getClass().getName(); }
                assert want.equals(got) : g + " " + f + " stock " + want + " fast " + got;
            }
        }
    }

    static void canPlaceThreadSafe() {
        var g = List.of("floors*", "!floors_bad?", "*x1");
        boolean ok = java.util.stream.IntStream.range(0, 20000).parallel().allMatch(i -> StreamFast.canPlace(g, i % 2 == 0 ? "floors_x1" : "floors_bad1") == stockCanPlace(g, i % 2 == 0 ? "floors_x1" : "floors_bad1"));
        assert ok;
    }

    static void canPlaceRewrite() {
        byte[] orig = FastTest.bytes(StreamRewrites.WGU + ".class");
        byte[] tr = StreamRewrites.canPlace(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr);
        assert StreamRewrites.canPlace(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }
}

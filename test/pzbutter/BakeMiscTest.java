package pzbutter;

import java.util.HashMap;

final class BakeMiscTest {
    private BakeMiscTest() {}

    static void run() {
        topUpFirstShortSizeOnly();
        topUpCappedPerFrame();
        topUpZeroOff();
        topUpStepMakesChunks();
        keepRectContains();
        planNearestFirst();
        planBudgetHalvesOnSlowFrame();
        objectDirtImmediate();
        zoomRetainResetsOnWorldExit();
        reuseOnlySameSquaresSameOrder();
        reuseOutputEqualsStockSort();
        chunkReuseClears();
        outOfRangeIndexStock();
        lazyFlipTable();
        reachBoxTests();
        treeDirectSwapsAndRestores();
        programGuards();
        rewrites();
    }

    static void topUpFirstShortSizeOnly() {
        assert BakeMisc.topUpCount(10, 0, 32, 2) == 2 : "the first short size gets the chunks, the second waits";
        assert BakeMisc.topUpCount(32, 5, 32, 2) == -2 : "first full: second size";
        assert BakeMisc.topUpCount(40, 40, 32, 2) == 0 : "both full";
    }

    static void topUpCappedPerFrame() {
        assert BakeMisc.topUpCount(31, 0, 32, 2) == 1 : "no more than missing";
        assert BakeMisc.topUpCount(0, 0, 32, 2) == 2 && BakeMisc.topUpCount(0, 0, 32, 0) == 1 : "per frame floors at 1";
    }

    static void topUpZeroOff() {
        assert BakeMisc.topUpCount(0, 0, 0, 2) == 0 && BakeMisc.topUpCount(0, 0, -3, 2) == 0;
        int t = RenderTopUp.target; var p = RenderTopUp.pool;
        try {
            RenderTopUp.target = 0;
            RenderTopUp.pool = new RenderTopUp.Pool() { public int free(int h) { throw new AssertionError(); } public void make(int w, int h) { throw new AssertionError(); } };
            RenderTopUp.tick(0);
        } finally { RenderTopUp.target = t; RenderTopUp.pool = p; }
    }

    static void topUpStepMakesChunks() {
        int t = RenderTopUp.target, pf = RenderTopUp.perFrame; var p = RenderTopUp.pool;
        HashMap<Integer, Integer> free = new HashMap<>();
        int[] made = {0};
        try {
            RenderTopUp.target = 3; RenderTopUp.perFrame = 2;
            RenderTopUp.pool = new RenderTopUp.Pool() {
                public int free(int h) { return free.getOrDefault(h, 0); }
                public void make(int w, int h) { free.merge(h, 1, Integer::sum); made[0]++; }
            };
            int[] s = {512, 512, 1024, 1024};
            RenderTopUp.sizer = z -> s;
            assert RenderTopUp.step(1f) == 2 && free.get(s[1]) == 2;
            assert RenderTopUp.step(1f) == 1 && free.get(s[1]) == 3 : "the last missing one";
            assert RenderTopUp.step(1f) == 2 && free.get(s[3]) == 2 : "then the second size";
            assert RenderTopUp.step(1f) == 1 && RenderTopUp.step(1f) == 0 && made[0] == 6;
        } finally { RenderTopUp.target = t; RenderTopUp.perFrame = pf; RenderTopUp.pool = p; RenderTopUp.sizer = RenderTopUp::sizes; }
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.topUp(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        assert BakeRewrites.topUp(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        byte[] b = BakeRewrites.zoomCheck(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BakeRewrites.zoomLevel(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] both = BakeRewrites.zoomLevel(BakeRewrites.zoomCheck(BakeRewrites.topUp(FastTest.bytes(BakeRewrites.CELL + ".class"), cl), cl), cl);
        assert both != null && ZombieMemoTest.verified(both) : "all three on FBORenderCell";
        byte[] t = BakeRewrites.translucentOrder(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        assert BakeRewrites.translucentOrder(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        byte[] tl = BakeRewrites.treeLazy(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert tl != null && ZombieMemoTest.verified(tl);
        assert BakeRewrites.treeLazy(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        byte[] rc = BakeRewrites.reach(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert rc != null && ZombieMemoTest.verified(rc);
        assert BakeRewrites.reach(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        byte[] td = BakeRewrites.treeDirect(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert td != null && ZombieMemoTest.verified(td);
        assert BakeRewrites.treeDirect(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        byte[] sp = BakeRewrites.stencilProgram(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert sp != null && ZombieMemoTest.verified(sp);
        byte[] wp = BakeRewrites.weatherProgram(FastTest.bytes("zombie/iso/weather/fx/WeatherParticleDrawer.class"), cl);
        assert wp != null && ZombieMemoTest.verified(wp);
        assert BakeRewrites.stencilProgram(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && BakeRewrites.weatherProgram(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert BakeRewrites.zoomCheck(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && BakeRewrites.zoomLevel(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void keepRectContains() {
        // a 100 x 50 level at the screen centre of an 800 x 600 screen: kept at any widest zoom
        assert BakeMisc.keepRect(350, 275, 100, 50, 800, 600, 1f, 0.5f);
        // far right, off screen by 2000 px at zoom 1: at half the zoom it is 1000 px out, still outside rect + margin
        assert !BakeMisc.keepRect(2800, 275, 100, 50, 800, 600, 1f, 0.5f);
        // the same level is kept when the widest zoom is a tenth of the current one
        assert BakeMisc.keepRect(2800, 275, 100, 50, 800, 600, 1f, 0.1f);
        assert !BakeMisc.keepRect(0, 0, 10, 10, 800, 600, 0f, 0.5f) && !BakeMisc.keepRect(0, 0, 10, 10, 800, 600, 1f, 0f) : "no zoom, no keep";
    }

    static void planNearestFirst() {
        int[] p = BakeMisc.planNearest(new double[] {9, 1, 4, 1, 16}, 3);
        assert java.util.Arrays.equals(p, new int[] {1, 3, 2}) : java.util.Arrays.toString(p);
        assert BakeMisc.planNearest(new double[] {2}, 5).length == 1;
    }

    static void planBudgetHalvesOnSlowFrame() {
        assert BakeMisc.planBudget(0, 0f, 10, 12) == 6 : "starts at 4, a fast frame adds 2";
        assert BakeMisc.planBudget(12, 11f, 10, 12) == 6 : "a slow frame halves";
        assert BakeMisc.planBudget(6, 11f, 10, 12) == 4 && BakeMisc.planBudget(4, 11f, 10, 12) == 4 : "never under 4";
        assert BakeMisc.planBudget(12, 5f, 10, 12) == 12 : "never over the maximum";
        assert BakeMisc.planBudget(8, 9f, 10, 12) == 8 : "between 3/4 and the limit: unchanged";
        assert BakeMisc.planBudget(4, 5f, 10, 2) == 4 : "a maximum under 4 still leaves 4";
    }

    static void objectDirtImmediate() {
        long u = BakeMisc.URGENT;
        for (long f : new long[] {zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBJECT_ADD, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_ITEM_MODIFY,
                                  zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBSCURING, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_CREATE}) assert (u & f) != 0;
        for (long f : new long[] {zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_LIGHTING, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_REDRAW,
                                  zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_TREES, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_CUTAWAYS}) assert (u & f) == 0 : "held: " + f;
    }

    static void zoomRetainResetsOnWorldExit() {
        ZoomRetain.budget = 12; ZoomRetain.lastFrameMs = 30;
        ZoomRetain.reset();
        assert ZoomRetain.budget == 4 && ZoomRetain.lastFrameMs == 0 && ZoomRetain.state[0].pending.isEmpty();
        boolean on = ZoomRetain.on;
        try {
            ZoomRetain.on = false;
            ZoomRetain.plan(0);   // off: nothing happens, nothing throws
            assert ZoomRetain.lastFrameAt == 0;
        } finally { ZoomRetain.on = on; }
    }

    private static final class Sq { final int x, y; Sq(int x, int y) { this.x = x; this.y = y; } }
    private static long xy(Object o) { Sq s = (Sq) o; return (long) s.x << 32 | s.y & 0xFFFFFFFFL; }

    static void reuseOnlySameSquaresSameOrder() {
        Sq a = new Sq(1, 1), b = new Sq(2, 1), c = new Sq(3, 5), d = new Sq(0, 2);
        var e = TranslucentOrder.capture(java.util.List.of(a, b), java.util.List.of(c), java.util.List.of(d), java.util.List.of(d, a, b, c), BakeMiscTest::xy);
        assert TranslucentOrder.sameInputs(e, java.util.List.of(a, b), java.util.List.of(c), java.util.List.of(d), BakeMiscTest::xy);
        assert !TranslucentOrder.sameInputs(e, java.util.List.of(b, a), java.util.List.of(c), java.util.List.of(d), BakeMiscTest::xy) : "order";
        assert !TranslucentOrder.sameInputs(e, java.util.List.of(a), java.util.List.of(b, c), java.util.List.of(d), BakeMiscTest::xy) : "the same squares in other lists";
        assert !TranslucentOrder.sameInputs(e, java.util.List.of(a, b), java.util.List.of(c), java.util.List.of(), BakeMiscTest::xy) : "fewer";
        assert !TranslucentOrder.sameInputs(e, java.util.List.of(a, b), java.util.List.of(new Sq(3, 5)), java.util.List.of(d), BakeMiscTest::xy) : "another square object";
        assert !TranslucentOrder.sameInputs(null, java.util.List.of(), java.util.List.of(), java.util.List.of(), BakeMiscTest::xy);
        long[] before = e.xy.clone();
        assert java.util.Arrays.equals(before, e.xy);
        // a pooled square object moved to other coordinates is not the same input
        class M { int x = 1, y = 1; }
        M m = new M();
        var e2 = TranslucentOrder.capture(java.util.List.of(m), java.util.List.of(), java.util.List.of(), java.util.List.of(m), o -> (long) ((M) o).x << 32 | ((M) o).y);
        m.x = 9;
        assert !TranslucentOrder.sameInputs(e2, java.util.List.of(m), java.util.List.of(), java.util.List.of(), o -> (long) ((M) o).x << 32 | ((M) o).y) : "same object, new position";
    }

    static void reuseOutputEqualsStockSort() {
        java.util.Random r = new java.util.Random(7);
        for (int round = 0; round < 50; round++) {
            java.util.List<Sq> pool = new java.util.ArrayList<>();
            for (int i = 0; i < 12; i++) pool.add(new Sq(r.nextInt(8), r.nextInt(8)));
            java.util.List<Sq> a = pool.subList(0, 5), b = pool.subList(3, 9), c = pool.subList(6, 12);
            var want = TranslucentOrder.stock(c, b, a, o -> ((Sq) o).x + (long) ((Sq) o).y * 2048);
            var e = TranslucentOrder.capture(a, b, c, want, BakeMiscTest::xy);
            assert TranslucentOrder.sameInputs(e, a, b, c, BakeMiscTest::xy);
            assert java.util.Arrays.asList(e.out).equals(want) : "the kept order is the stock order";
            for (int i = 1; i < want.size(); i++) {
                Sq p = (Sq) want.get(i - 1), q = (Sq) want.get(i);
                assert p.x + (long) p.y * 2048 <= q.x + (long) q.y * 2048 : "sorted by x + y * 256 * maxX";
            }
            assert new java.util.HashSet<>(want).size() == want.size() : "no duplicates";
        }
    }

    static void chunkReuseClears() {
        TranslucentOrder.kept.put(null, new TranslucentOrder.Entry[256]);
        TranslucentOrder.reused = 5;
        TranslucentOrder.reset();
        assert TranslucentOrder.kept.isEmpty() && TranslucentOrder.reused == 0;
    }

    static void outOfRangeIndexStock() {
        assert TranslucentOrder.slot(0, -32) == 0 && TranslucentOrder.slot(3, 31) == 255;
        assert TranslucentOrder.slot(4, 0) == -1 && TranslucentOrder.slot(-1, 0) == -1 && TranslucentOrder.slot(0, 32) == -1 && TranslucentOrder.slot(0, -33) == -1;
        boolean on = TranslucentOrder.on;
        try {
            TranslucentOrder.on = true;
            assert !TranslucentOrder.reuse(null, 0, 40, new java.util.ArrayList<>(), java.util.List.of(), java.util.List.of(), java.util.List.of()) : "a level out of range: stock";
            TranslucentOrder.on = false;
            assert !TranslucentOrder.reuse(null, 0, 0, new java.util.ArrayList<>(), java.util.List.of(), java.util.List.of(), java.util.List.of()) : "off: stock";
        } finally { TranslucentOrder.on = on; }
    }

    static void lazyFlipTable() {
        // was baked, now translucent: leaves the bake -> dirty at once
        assert ChunkTrees.dirtyOnFlip(true, false, false, true);
        // was baked, starts to fade, still bakeable: leaves the bake (fading trees are drawn per frame)
        assert ChunkTrees.dirtyOnFlip(true, true, true, true);
        // not baked (translucent or fading), flips with no change of membership: skipped
        assert !ChunkTrees.dirtyOnFlip(false, false, true, false) && !ChunkTrees.dirtyOnFlip(false, false, false, false);
        // fade end while still translucent: membership unchanged
        assert !ChunkTrees.dirtyOnFlip(false, false, false, false);
        // back in the bake: not dirtied now, it lingers
        assert !ChunkTrees.dirtyOnFlip(false, true, false, true) && ChunkTrees.lingers(false, true, false);
        assert !ChunkTrees.lingers(true, true, false) && !ChunkTrees.lingers(false, true, true) && !ChunkTrees.lingers(false, false, false);
        TreeLazy.reset();
        assert !TreeLazy.lingering(new Object()) && !TreeLazy.lingering(null);
    }

    static void reachBoxTests() {
        int[][] box = {{1000, 500, 1200, 650}};
        // a tree 400 px left of the box: not within 256 (box x-64..x+64 -> right edge at 336 + 256 < 1000)
        assert !ChunkTrees.reaches(200, 600, box, 256);
        assert ChunkTrees.reaches(200, 600, box, 800) : "a big margin reaches";
        assert ChunkTrees.reaches(1100, 600, box, 0) : "inside";
        assert ChunkTrees.reaches(1263, 600, box, 0) && !ChunkTrees.reaches(1265, 600, box, 0) : "the box edge is exclusive at x + 64";
        assert ChunkTrees.reaches(1100, 500 + 192 + 60, box, 0) == (500 + 192 + 60 - 192 < 650) : "vertical: the sprite reaches up 192";
        assert !ChunkTrees.reaches(0, 0, new int[0][], 256) : "no mask drawn: nothing reaches";
        // the marked box of an alpha plane: texels above 25
        byte[] a = new byte[10 * 8];
        assert ChunkTrees.markedBox(a, 10, 8) == null;
        a[2 * 10 + 3] = (byte) 200; a[5 * 10 + 7] = (byte) 26; a[1 * 10 + 1] = 25;
        assert java.util.Arrays.equals(ChunkTrees.markedBox(a, 10, 8), new int[] {3, 2, 8, 6}) : "alpha 25 is not marked, 26 is";
        // the unread mask counts as its whole area; a read one is scaled by 2 and moved to its area
        var as = java.util.List.of(new int[] {100, 200, 300, 400, 100, 100});
        var old = CutawayReach.areas; int[] b = CutawayReach.boxes[0];
        try {
            CutawayReach.areas = () -> as;
            CutawayReach.boxes[0] = null;
            assert java.util.Arrays.equals(CutawayReach.marked()[0], new int[] {100, 200, 300, 400});
            CutawayReach.boxes[0] = new int[] {10, 20, 30, 40, 100, 100};
            assert java.util.Arrays.equals(CutawayReach.marked()[0], new int[] {120, 240, 160, 280});
        } finally { CutawayReach.areas = old; CutawayReach.boxes[0] = b; }
        boolean on = CutawayReach.on;
        try {
            CutawayReach.on = false;
            assert CutawayReach.filter(true, new Object()) && !CutawayReach.filter(false, new Object()) : "off: stock answer";
            CutawayReach.on = true;
            assert !CutawayReach.filter(false, new Object()) && CutawayReach.filter(true, "not a tree") : "a non-tree and a stock false pass through";
        } finally { CutawayReach.on = on; }
    }

    static void treeDirectSwapsAndRestores() {
        Object[] cur = {"batch"};
        var old = TreeDirect.holder; boolean on = TreeDirect.on;
        try {
            TreeDirect.holder = new TreeDirect.Holder() { public Object get() { return cur[0]; } public void set(Object o) { cur[0] = o; } };
            TreeDirect.on = true;
            TreeDirect.enter("not a tree");
            assert cur[0].equals("batch") : "a non-tree keeps the batch";
            TreeDirect.exit();
            assert cur[0].equals("batch");
            TreeDirect.on = false;
            TreeDirect.enter(null);
            assert cur[0].equals("batch");
        } finally { TreeDirect.holder = old; TreeDirect.on = on; }
    }

    static void programGuards() {
        boolean so = ProgramGuards.stencilOn, wo = ProgramGuards.weatherOn, ck = ProgramGuards.check;
        var q = ProgramGuards.queue; var rs = ProgramGuards.restore; var rec = ProgramGuards.record; var drv = ProgramGuards.driver;
        try {
            java.util.List<Runnable> queued = new java.util.ArrayList<>();
            int[] restored = {0};
            ProgramGuards.queue = queued::add;
            ProgramGuards.restore = () -> restored[0]++;
            ProgramGuards.stencilOn = false;
            ProgramGuards.beforeStencilMask();
            assert queued.isEmpty() : "off: no drawer";
            ProgramGuards.stencilOn = true;
            ProgramGuards.beforeStencilMask();
            assert queued.size() == 1 && restored[0] == 0 : "queued, not run on the game thread";
            queued.get(0).run();
            assert restored[0] == 1 : "the render-side draw restores the default program";
            // weather: the record when known, the driver when not
            int[] asked = {0};
            ProgramGuards.driver = p -> { asked[0]++; return 77; };
            ProgramGuards.weatherOn = true; ProgramGuards.check = false;
            ProgramGuards.record = () -> 12;
            assert ProgramGuards.getInteger(35725) == 12 && asked[0] == 0 : "the record, no driver query";
            ProgramGuards.record = () -> 0;
            assert ProgramGuards.getInteger(35725) == 77 && asked[0] == 1 : "unknown record: the driver";
            ProgramGuards.record = () -> -1;
            assert ProgramGuards.getInteger(35725) == 77 : "forgotten record (-1): the driver";
            ProgramGuards.record = () -> 12;
            assert ProgramGuards.getInteger(1234) == 77 : "another query goes to the driver";
            ProgramGuards.weatherOn = false;
            assert ProgramGuards.getInteger(35725) == 77 : "off: the driver";
            ProgramGuards.weatherOn = true; ProgramGuards.check = true;
            long m = ProgramGuards.mismatches;
            assert ProgramGuards.getInteger(35725) == 12 && ProgramGuards.mismatches == m + 1 : "check on: the driver disagrees, counted";
        } finally {
            ProgramGuards.stencilOn = so; ProgramGuards.weatherOn = wo; ProgramGuards.check = ck;
            ProgramGuards.queue = q; ProgramGuards.restore = rs; ProgramGuards.record = rec; ProgramGuards.driver = drv;
        }
    }
}

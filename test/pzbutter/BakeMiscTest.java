package pzbutter;

import java.util.HashMap;

final class BakeMiscTest {
    private BakeMiscTest() {}

    /** A square at or under the character's level is never forced: answered without the per-player data; one above goes on into the game's code. */
    private static void groundNotForced() throws Exception {
        byte[] b = BakeRewrites.groundNotForced(FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderCutaways.class"), BakeMiscTest.class.getClassLoader());
        ZombieMemoTest.verified(b);
        Class<?> c = new ClassLoader(BakeMiscTest.class.getClassLoader()) { Class<?> define() { return defineClass(null, b, 0, b.length); } }.define();
        Object cutaways = ModScanTest.unsafe().allocateInstance(c);
        var square = (zombie.iso.IsoGridSquare) ModScanTest.unsafe().allocateInstance(zombie.iso.IsoGridSquare.class);
        var ask = c.getMethod("isForceRenderSquare", int.class, zombie.iso.IsoGridSquare.class);
        var camera = zombie.iso.IsoCamera.frameState;
        float was = camera.camCharacterZ;
        try {
            camera.camCharacterZ = 1.6f;
            for (int z = -2; z <= 1; z++) { square.z = z; assert ask.invoke(cutaways, 0, square).equals(false) : "level " + z; }
            square.z = 2;
            try { ask.invoke(cutaways, 0, square); assert false : "the level above has to reach the game's code"; }
            catch (java.lang.reflect.InvocationTargetException e) { assert e.getCause() instanceof NullPointerException : e.getCause(); }
        } finally { camera.camCharacterZ = was; }
    }

    static void run() throws Exception {
        groundNotForced();
        topUpFirstShortSizeOnly();
        topUpCappedPerFrame();
        topUpZeroOff();
        topUpStepMakesChunks();
        keepRectContains();
        planNearestFirst();
        planBudgetHalvesOnSlowFrame();
        objectDirtImmediate();
        zoomRetainResetsOnWorldExit();
        maskOrderEqualsStockSort();
        maskOrderFallsBack();
        lazyFlipTable();
        otherBakesAbsorbTheLinger();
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
        assert (u & zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_CORPSE) != 0 : "a changed body redraws at once";
        for (long f : new long[] {zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBJECT_ADD, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_ITEM_MODIFY,
                                  zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_OBSCURING, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_CREATE}) assert (u & f) != 0;
        for (long f : new long[] {zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_LIGHTING, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_REDRAW,
                                  zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_TREES, zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_CUTAWAYS}) assert (u & f) == 0 : "held: " + f;
    }

    static void zoomRetainResetsOnWorldExit() {
        ZoomRetain.budget = 4; ZoomRetain.lastFrameMs = 30;
        ZoomRetain.reset();
        assert ZoomRetain.budget == 12 : "the first plan may take 12";
        assert ZoomRetain.lastFrameMs == 0 && ZoomRetain.state[0].pending.isEmpty();
        boolean on = ZoomRetain.on;
        try {
            ZoomRetain.on = false;
            ZoomRetain.plan(0);   // off: nothing happens, nothing throws
            assert ZoomRetain.lastFrameAt == 0;
        } finally { ZoomRetain.on = on; }
    }

    private static final class Sq { final int x, y; Sq(int x, int y) { this.x = x; this.y = y; } }
    /** The test's squares all belong to chunk (0, 0); anything outside 8 x 8 is foreign. */
    private static int bit(Object o, Object chunk, int level) { Sq s = (Sq) o; return s.x < 0 || s.x > 7 || s.y < 0 || s.y > 7 ? -1 : s.y << 3 | s.x; }

    private static boolean order(java.util.List<?> items, java.util.List<?> frames, java.util.List<?> translucent, java.util.ArrayList<Object> out) {
        return TranslucentOrder.ordered(items, frames, translucent, BakeMiscTest::bit, null, 0, out);
    }

    static void maskOrderEqualsStockSort() {
        java.util.Random r = new java.util.Random(7);
        for (int round = 0; round < 200; round++) {
            Sq[] grid = new Sq[64];
            for (int i = 0; i < 64; i++) grid[i] = new Sq(i & 7, i >> 3);
            java.util.List<Sq> pool = new java.util.ArrayList<>(java.util.List.of(grid));
            java.util.Collections.shuffle(pool, r);
            int n = r.nextInt(65);
            java.util.List<Sq> items = pool.subList(0, n / 2), frames = new java.util.ArrayList<>(pool.subList(n / 3, n)), translucent = pool.subList(0, n);
            if (!frames.isEmpty()) frames.add(frames.get(0));   // frames and translucent squares are de-duplicated by stock too
            var out = new java.util.ArrayList<Object>();
            assert order(items, frames, translucent, out);
            assert out.equals(TranslucentOrder.stock(items, frames, translucent, o -> ((Sq) o).x + (long) ((Sq) o).y * 2048)) : "round " + round;
        }
    }

    static void maskOrderFallsBack() {
        Sq a = new Sq(1, 1), twin = new Sq(1, 1), far = new Sq(9, 0);
        var out = new java.util.ArrayList<Object>();
        assert !order(java.util.List.of(a), java.util.List.of(twin), java.util.List.of(), out) && out.isEmpty() : "two objects on one position";
        assert !order(java.util.List.of(a, a), java.util.List.of(), java.util.List.of(), out) && out.isEmpty() : "stock keeps a square listed twice in items";
        assert !order(java.util.List.of(a), java.util.List.of(), java.util.List.of(far), out) && out.isEmpty() : "another chunk";
        assert order(java.util.List.of(), java.util.List.of(), java.util.List.of(), out) && out.isEmpty();
        assert order(java.util.List.of(a), java.util.List.of(a), java.util.List.of(a), out) && out.equals(java.util.List.of(a)) : "nothing left over from a refused pass";
        out.clear();
        // two levels share the lists: the other one's squares are left out, as the game skips them when it draws
        assert TranslucentOrder.ordered(java.util.List.of(), java.util.List.of(), java.util.List.of(far, a, twin), (o, c, z) -> o == twin ? TranslucentOrder.OTHER_LEVEL : ((Sq) o).x, null, 0, out)
            && out.equals(java.util.List.of(a, far)) : out;
        boolean on = TranslucentOrder.on;
        try {
            TranslucentOrder.on = false;
            assert !TranslucentOrder.reuse(null, 0, 0, new java.util.ArrayList<>(), java.util.List.of(), java.util.List.of(), java.util.List.of()) : "off: stock";
        } finally { TranslucentOrder.on = on; }
    }

    /** A level that bakes for any reason takes its waiting trees back, so they cost no bake of their own. */
    static void otherBakesAbsorbTheLinger() {
        var w = new TreeLazy.Waiting<String, String>();
        String c1 = "c1", c2 = "c2", a1 = "a1", a2 = "a2", b1 = "b1", far = "a3", lost = "lost";
        w.put(a1, c1, 1); w.put(a2, c1, 1); w.put(b1, c1, 1); w.put(far, c2, 1); w.put(lost, null, 1);
        var back = new java.util.ArrayList<String>();
        assert w.absorb(c1, t -> t.startsWith("a"), back::add) == 2;
        java.util.Collections.sort(back);
        assert back.equals(java.util.List.of(a1, a2)) && w.all.size() == 3 && w.all.containsKey(b1) && w.all.containsKey(far) : back + " " + w.all.keySet();
        assert w.absorb(c1, t -> false, back::add) == 0 && w.absorb("never seen", t -> true, back::add) == 0 && back.size() == 2;
        // a tree that waits again from another chunk is in one list only, and no chunk stays listed without trees
        w.put(b1, c2, 2);
        assert w.absorb(c1, t -> true, back::add) == 0 && w.chunks() == 1 && w.all.get(b1).until() == 2;
        w.remove(b1); w.remove(far); w.remove(lost); w.remove("never seen");
        assert w.all.isEmpty() && w.chunks() == 0 : "a chunk that is gone must not be kept";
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

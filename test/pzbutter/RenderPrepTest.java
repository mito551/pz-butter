package pzbutter;

/** Phase H: render preparation off the game thread. */
final class RenderPrepTest {
    private RenderPrepTest() {}

    static void run() {
        visJoinWaits();
        visFailureStickyInline();
        visSplitScreenOff();
        visWorkerOnly();
        visRewrites();
        workerCountEqualsStock();
        keepSkipsOnlyCounted();
        batchFailureRecountsInline();
        countRewrites();
    }

    static void visJoinWaits() {
        var h = new RenderPrep.Handoff("t-join");
        try {
            Object drawer = new Object(), other = new Object();
            int[] done = {0};
            boolean[] onWorker = {false};
            assert h.start(drawer, () -> {
                try { Thread.sleep(60); } catch (InterruptedException ignored) { }
                onWorker[0] = h.onWorker();
                done[0] = 1;
            });
            assert !h.onWorker() : "the game thread is not the worker";
            assert !h.join(other) : "another drawer: compute inline";
            assert h.join(drawer) && done[0] == 1 : "join waits for the worker";
            assert h.waits == 1 && h.joins == 1 && h.inline == 1 : h.waits + " " + h.joins + " " + h.inline;
            assert onWorker[0] : "ran on the worker";
            assert !h.join(drawer) : "taken: the second join is inline";
        } finally { h.stop(); }
    }

    static void visFailureStickyInline() {
        var h = new RenderPrep.Handoff("t-fail");
        try {
            Object d = new Object();
            assert h.start(d, () -> { throw new IllegalStateException("boom"); });
            assert !h.join(d) && h.failed() : "a failed worker joins as inline";
            assert !h.start(d, () -> { }) : "sticky: nothing starts after a failure";
            assert !h.join(d);
        } finally { h.stop(); }
    }

    static void visSplitScreenOff() {
        assert RenderPrep.visAllowed(1, true, true);
        assert !RenderPrep.visAllowed(2, true, true) : "split screen";
        assert !RenderPrep.visAllowed(1, false, true) : "vision polygon option off";
        assert !RenderPrep.visAllowed(1, true, false) : "new visibility option off";
    }

    static void visWorkerOnly() {
        var h = new RenderPrep.Handoff("t-unjoined");
        try {
            Object a = new Object(), b = new Object();
            int[] ran = {0};
            assert h.start(a, () -> ran[0]++);
            assert h.start(b, () -> ran[0]++) : "a task never joined is waited for, then replaced";
            assert ran[0] == 1 : "the first one ended before the second started";
            assert h.join(b) && ran[0] == 2;
        } finally { h.stop(); }
    }

    static void visRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] e = BakeRewrites.visEntry(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] j = BakeRewrites.visJoin(FastTest.bytes("zombie/vispoly/VisibilityPolygon2.class"), cl);
        assert j != null && ZombieMemoTest.verified(j);
        byte[] w = BakeRewrites.visWalk(FastTest.bytes("zombie/vispoly/VisibilityPolygon2$Drawer.class"), cl);
        assert w != null && ZombieMemoTest.verified(w);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.visEntry(z, cl) == null && BakeRewrites.visJoin(z, cl) == null && BakeRewrites.visWalk(z, cl) == null;
    }

    // ---- H2 ----

    private static void set(Object o, String f, Object v) throws Exception {
        var fld = o.getClass().getDeclaredField(f);
        fld.setAccessible(true);
        fld.set(o, v);
    }

    static void workerCountEqualsStock() {
        try {
            var occ = zombie.iso.fboRenderChunk.FBORenderOcclusion.getInstance();
            var rnd = new java.util.Random(7);
            for (int round = 0; round < 200; round++) {
                int x1 = rnd.nextInt(20) - 10, y1 = rnd.nextInt(20) - 10, w = 1 + rnd.nextInt(40), h = 1 + rnd.nextInt(40);
                int[] cells = new int[w * h];
                for (int i = 0; i < cells.length; i++) cells[i] = rnd.nextInt(4) == 0 ? rnd.nextInt(5) - 3 : -32 + (rnd.nextInt(3) == 0 ? rnd.nextInt(40) : 0);
                set(occ, "enabled", true); set(occ, "occludedGridX1", x1); set(occ, "occludedGridY1", y1);
                set(occ, "occludedGridX2", x1 + w - 1); set(occ, "occludedGridY2", y1 + h - 1); set(occ, "occludedGrid", cells);
                var g = new RenderPrep.Grid(cells, x1, y1, x1 + w - 1, y1 + h - 1);
                for (int q = 0; q < 300; q++) {
                    int x = x1 - 4 + rnd.nextInt(w + 12), y = y1 - 4 + rnd.nextInt(h + 12), z = rnd.nextInt(6) - 1;
                    assert occ.isOccluded(x, y, z) == RenderPrep.occluded(g, x, y, z) : "occluded " + x + "," + y + "," + z;
                }
                int[][] sx = new int[3][], sy = new int[3][];
                for (int z = 0; z < 3; z++) {
                    int n = rnd.nextInt(65);
                    sx[z] = new int[64]; sy[z] = new int[64];
                    for (int i = 0; i < n; i++) { sx[z][i] = x1 + rnd.nextInt(w + 6); sy[z][i] = y1 + rnd.nextInt(h + 6); }
                    sx[z][63] = n;     // the count is kept in the last slot (n <= 63 below)
                    if (n == 64) sx[z][63] = 0;
                }
                RenderPrep.Source src = (z, xs, ys) -> {
                    int n = sx[z][63];
                    System.arraycopy(sx[z], 0, xs, 0, n); System.arraycopy(sy[z], 0, ys, 0, n);
                    return n;
                };
                for (boolean cheap : new boolean[] {false, true}) {
                    int want = 0;
                    outer:
                    for (int z = 0; z < 3; z++) {
                        int[] xs = new int[64], ys = new int[64];
                        int n = src.squares(z, xs, ys);
                        for (int i = 0; i < n; i++) {
                            if (occ.isOccluded(xs[i], ys[i], z)) continue;
                            if (cheap) { want = 1; break outer; }
                            want++;
                        }
                    }
                    assert RenderPrep.count(g, cheap, 0, 2, src) == want : "count cheap=" + cheap;
                }
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    static void keepSkipsOnlyCounted() {
        var lv = new zombie.iso.fboRenderChunk.FBORenderLevels(0, null);
        RenderPrep.reset();
        assert !RenderPrep.keep(false, lv, 0, 0) : "no occlusion change: no count at all";
        assert RenderPrep.keep(true, lv, 0, 0) : "not counted: stock counts";
        try { var f = RenderPrep.class.getDeclaredField("DONE"); f.setAccessible(true); ((java.util.IdentityHashMap<Object, Long>[]) f.get(null))[0].put(lv, 1L << (2 + 32)); }
        catch (Exception e) { throw new AssertionError(e); }
        assert !RenderPrep.keep(true, lv, 2, 0) : "counted level is skipped";
        assert RenderPrep.keep(true, lv, 0, 0) && RenderPrep.keep(true, lv, -2, 0) : "another level of the same chunk is not";
        assert RenderPrep.keep(true, lv, 2, 1) : "another player is not";
        RenderPrep.reset();
        assert RenderPrep.keep(true, lv, 2, 0) : "reset forgets";
    }

    static void batchFailureRecountsInline() {
        boolean on = RenderPrep.countOn;
        RenderPrep.countOn = true;
        FastTransform.applied.add("occlusionCountParallel|zombie/iso/fboRenderChunk/FBORenderCell");
        try {
            var lv = new zombie.iso.fboRenderChunk.FBORenderLevels(0, null);
            var bad = new java.util.ArrayList<Object>();
            bad.add("not a chunk");
            for (int i = 0; i < 2; i++) RenderPrep.countStart(bad, true, 0);
            assert RenderPrep.keep(true, lv, 0, 0) : "a failed frame leaves the stock count";
            assert !RenderPrep.countBrokenForTest() : "two failures do not stop it";
            RenderPrep.countStart(bad, true, 0);
            assert RenderPrep.countBrokenForTest() : "three in a row stop it for the session";
        } finally {
            RenderPrep.countOn = on;
            RenderPrep.countResetForTest();
            FastTransform.applied.remove("occlusionCountParallel|zombie/iso/fboRenderChunk/FBORenderCell");
        }
    }

    static void countRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] cell = FastTest.bytes(BakeRewrites.CELL + ".class");
        byte[] e = BakeRewrites.countEntry(cell, cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] k = BakeRewrites.countKeep(cell, cl);
        assert k != null && ZombieMemoTest.verified(k);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.countEntry(z, cl) == null && BakeRewrites.countKeep(z, cl) == null;
    }
}

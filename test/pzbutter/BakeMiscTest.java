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
}

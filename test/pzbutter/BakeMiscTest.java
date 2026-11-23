package pzbutter;

import java.util.HashMap;

final class BakeMiscTest {
    private BakeMiscTest() {}

    static void run() {
        topUpFirstShortSizeOnly();
        topUpCappedPerFrame();
        topUpZeroOff();
        topUpStepMakesChunks();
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
    }
}

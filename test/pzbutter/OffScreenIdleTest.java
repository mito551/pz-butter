package pzbutter;

import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/** offScreenIdle: a chunk off screen is gone through once, and again after anything that could have given it a texture or a level. */
final class OffScreenIdleTest {
    static void run() throws Exception {
        boolean on = OffScreenIdle.guard.on;
        try {
            OffScreenIdle.guard.on = true;
            OffScreenIdle.clear();
            IsoChunk c = chunk(20, -3, 0, 2);
            FBORenderLevels l = c.getRenderLevels(0);
            texture(l, 1);
            l.setOnScreen(2, true);

            assert OffScreenIdle.firstLevel(c, 0) == 3 : "the game's own loop ends at once";
            assert !has(l, 1) && !l.isOnScreen(0) && !l.isOnScreen(2) : "the first pass frees and marks";

            texture(l, 1);   // behind our back, which the game never does
            OffScreenIdle.firstLevel(c, 0);
            assert has(l, 1) : "the second pass does nothing";
            OffScreenIdle.made(l);
            OffScreenIdle.firstLevel(c, 0);
            assert !has(l, 1) : "a texture made in between is freed";

            c.maxLevel = 4;
            texture(l, 4);
            assert OffScreenIdle.firstLevel(c, 0) == 5 && !has(l, 4) : "a chunk that grew is gone through again";

            IsoChunk far = chunk(20 + 13, -3, 0, 2);   // the same slot after the map moved on by its own width
            texture(far.getRenderLevels(0), 0);
            OffScreenIdle.firstLevel(far, 0);
            assert !has(far.getRenderLevels(0), 0) : "another chunk in the slot";

            texture(l, 0);
            OffScreenIdle.guard.on = false;
            assert OffScreenIdle.firstLevel(c, 0) == 0 && has(l, 0) : "off: the game's loop from the lowest level";
        } finally { OffScreenIdle.guard.on = on; OffScreenIdle.clear(); }

        var cl = ClassLoader.getSystemClassLoader();
        byte[] cell = FastTest.bytes(BakeRewrites.CELL + ".class");
        byte[] out = BakeRewrites.offScreenIdle(cell, cl);
        assert out != null && ZombieMemoTest.verified(out) : "checkNewlyOnScreenChunks has another shape";
        assert BakeRewrites.offScreenIdle(BakeRewrites.zoomCheck(cell, cl), cl) != null : "after zoomRetain";
        assert BakeRewrites.offScreenIdle(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    private static IsoChunk chunk(int wx, int wy, int min, int max) throws Exception {
        IsoChunk c = (IsoChunk) ModScanTest.unsafe().allocateInstance(IsoChunk.class);
        c.wx = wx; c.wy = wy; c.minLevel = min; c.maxLevel = max;
        Game.poke(IsoChunk.class, "renderLevels", c, new FBORenderLevels[4]);
        return c;
    }

    private static boolean has(FBORenderLevels l, int z) { return l.getFBOForLevel(z, 1.0f) != null; }

    private static void texture(FBORenderLevels l, int z) throws Exception {
        FBORenderChunk t = (FBORenderChunk) ModScanTest.unsafe().allocateInstance(FBORenderChunk.class);
        t.setRenderLevels(l);
        Game.poke(FBORenderChunk.class, "minLevel", t, z / 2 * 2);
        Object[] all = (Object[]) Game.peek(FBORenderLevels.class, "fbos", l);
        for (Object n : all) if ((int) Game.peek(n.getClass(), "minLevel", n) == z / 2 * 2) {
            Object info = ((Object[]) Game.peek(n.getClass(), "zoomInfo", n))[0];
            Game.poke(info.getClass(), "renderChunk", info, t);
        }
        assert has(l, z);
    }
}

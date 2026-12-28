package pzbutter;

import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * offScreenIdle: in every frame FBORenderCell.checkNewlyOnScreenChunks marks each level of every chunk off screen as off screen and frees its
 * textures. After one pass that left no texture there is nothing to do until the chunk is on screen again or gets a texture.
 */
@On(Threads.Kind.ANY)
public final class OffScreenIdle {
    private OffScreenIdle() {}

    public static final Guard guard = new Guard("offScreenIdle");
    /** At least IsoChunkMap.chunkGridWidth, so no two chunks of a map share a slot; a chunk keeps its slot while the map scrolls. */
    private static final int W = 13;
    /** By player and slot: the levels that need no pass, and the lowest and highest level the last pass went through. */
    private static final FBORenderLevels[][] DONE = new FBORenderLevels[4][W * W];
    private static final int[][] SPAN = new int[4][W * W];
    private static final LongAdder WORK = Work.counter("offScreenIdle");
    private static boolean check;   // @dev
    static final LongAdder STALE = Work.counter("offScreenIdleStale");   // @dev

    @Guarded("guard")
    public static void init() {
        check = Settings.flag("devOffScreenCheck");   // @dev
        WorldExit.join("offScreenIdle", OffScreenIdle::clear).holds(() -> WorldExit.filled(DONE));
        guard.arm();
    }

    static void clear() { for (var d : DONE) java.util.Arrays.fill(d, null); }

    private static int slot(IsoChunk c) { return Math.floorMod(c.wx, W) * W + Math.floorMod(c.wy, W); }

    /** In place of chunk.IsOnScreen(border): what is on screen needs a pass when it leaves. */
    public static boolean onScreen(IsoChunk c, boolean border, int p) {
        boolean on = c.IsOnScreen(border);
        if (on) DONE[p][slot(c)] = null;
        return on;
    }

    /** In place of chunk.minLevel, where the loop over the levels of a chunk off screen starts: past its end, the pass is made here. */
    public static int firstLevel(IsoChunk c, int p) {
        if (!guard.on) return c.minLevel;
        try {
            pass(c, p);
            return c.maxLevel + 1;
        } catch (Throwable t) { guard.fail(t); return c.minLevel; }
    }

    private static void pass(IsoChunk c, int p) {
        Threads.assertMain("offScreenIdle");
        FBORenderLevels l = c.getRenderLevels(p);
        int i = slot(c), span = c.minLevel << 16 | c.maxLevel & 0xffff;
        if (DONE[p][i] == l && SPAN[p][i] == span) {
            WORK.increment();
            if (check) for (int z = c.minLevel; z <= c.maxLevel; z++) if (hasTexture(l, z) || l.isOnScreen(z)) STALE.increment();   // @dev
            return;
        }
        boolean none = true;
        for (int z = c.minLevel; z <= c.maxLevel; z++) {
            l.setOnScreen(z, false);
            ZoomRetain.release(l, z, c, p);   // plain freeing while zoomRetain is off
            none &= !hasTexture(l, z);
        }
        DONE[p][i] = none ? l : null;
        SPAN[p][i] = span;
    }

    private static boolean hasTexture(FBORenderLevels l, int z) { return l.getFBOForLevel(z, 1.0f) != null || l.getFBOForLevel(z, 0.5f) != null; }

    /** FBORenderLevels.createFBOForLevel, the only place that gives a level a texture. */
    @Guarded(value = "guard", check = true)
    public static void made(Object levels) {
        FBORenderLevels l = (FBORenderLevels) levels;
        int p = l.getPlayerIndex(), i = slot(l.getChunk());
        if (DONE[p][i] == l) DONE[p][i] = null;
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderLevels", methodName = "createFBOForLevel")
    @Uses({"bakes"})
    public static class Made {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { made(self); }
    }
}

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
    /** 64 places a side: IsoChunkMap.chunkGridWidth is up to 19, with the key chunkGridWidth up to 41, so no two chunks of a map share a slot. */
    private static final int SHIFT = 6, MASK = (1 << SHIFT) - 1, SLOTS = 1 << (SHIFT * 2);
    /** Flat by (player, slot): keyed by IsoChunk so steady-state off-screen checks skip c.getRenderLevels(p). */
    private static final IsoChunk[] DONE = new IsoChunk[4 * SLOTS];
    private static final int[] SPAN = new int[4 * SLOTS];
    private static final LongAdder WORK = Work.counter("offScreenIdle");
    private static boolean check;   // @dev
    static final LongAdder STALE = Work.counter("offScreenIdleStale");   // @dev

    @Guarded("guard")
    public static void init() {
        check = Settings.flag("devOffScreenCheck");   // @dev
        WorldExit.join("offScreenIdle", OffScreenIdle::clear).holds(() -> WorldExit.filled(DONE));
        guard.arm();
    }

    static void clear() { java.util.Arrays.fill(DONE, null); }

    private static int slot(int p, IsoChunk c) { return (p << SHIFT * 2) | ((c.wx & MASK) << SHIFT) | (c.wy & MASK); }

    /** In place of chunk.IsOnScreen(border): what is on screen needs a pass when it leaves. */
    public static boolean onScreen(IsoChunk c, boolean border, int p) {
        if (!c.IsOnScreen(border)) return false;
        int i = slot(p, c);
        if (DONE[i] != null) DONE[i] = null;
        return true;
    }

    /** In place of chunk.minLevel, where the loop over the levels of a chunk off screen starts: past its end, the pass is made here. */
    public static int firstLevel(IsoChunk c, int p) {
        if (!guard.on) return c.minLevel;
        try { return pass(c, p); }
        catch (Throwable t) { guard.fail(t); return c.minLevel; }
    }

    private static int pass(IsoChunk c, int p) {
        Threads.assertMain("offScreenIdle");
        int min = c.minLevel, max = c.maxLevel;
        int i = slot(p, c), span = (min << 16) | (max & 0xffff);
        if (DONE[i] == c && SPAN[i] == span) {
            WORK.increment();
            if (check) { FBORenderLevels l = c.getRenderLevels(p); for (int z = min; z <= max; z++) if (hasTexture(l, z) || l.isOnScreen(z)) STALE.increment(); }   // @dev
            return max + 1;
        }
        return passSlow(c, p, min, max, i, span);
    }

    private static int passSlow(IsoChunk c, int p, int min, int max, int i, int span) {
        FBORenderLevels l = c.getRenderLevels(p);
        boolean none = true;
        for (int z = min; z <= max; z++) {
            l.setOnScreen(z, false);
            ZoomRetain.release(l, z, c, p);   // plain freeing while zoomRetain is off
            if (none && hasTexture(l, z)) none = false;
        }
        DONE[i] = none ? c : null;
        SPAN[i] = span;
        return max + 1;
    }

    private static boolean hasTexture(FBORenderLevels l, int z) { return l.getFBOForLevel(z, 1.0f) != null || l.getFBOForLevel(z, 0.5f) != null; }

    /** FBORenderLevels.createFBOForLevel, the only place that gives a level a texture. */
    @Guarded(value = "guard", check = true)
    public static void made(Object levels) {
        FBORenderLevels l = (FBORenderLevels) levels;
        IsoChunk c = l.getChunk();
        int i = slot(l.getPlayerIndex(), c);
        if (DONE[i] == c) DONE[i] = null;
    }

    @Patch(className = "zombie.iso.fboRenderChunk.FBORenderLevels", methodName = "createFBOForLevel")
    @Uses({"bakes"})
    public static class Made {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { made(self); }
    }
}

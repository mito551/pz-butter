package pzbutter;

import java.util.List;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import zombie.debug.DebugOptions;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * Plan 6 small keys (Task 3): bloodFadeFix and bakeMipLevels. The holders in ChunkPatches call these; the pure cores
 * are tested in ChunkTest.
 */
final class BakeMisc {
    private BakeMisc() {}

    private static final class Cfg { static final int MIP_LEVELS = Settings.num("bakeMipLevels"); }

    static void init() {
        ChunkPatches.bloodFadeGuard.arm();
        ChunkPatches.mipGuard.on = Settings.enabled && Settings.num("bakeMipLevels") > 0;
    }

    /** Pushed-out splats still fading are dropped before stock buckets them. */
    static void dropFading(List<?> fade) {
        fade.clear();
    }

    /** The stock mip build runs when the MipMaps debug option is on and the texture is not high-res. */
    static boolean mipApplies(int levels, boolean mipMapsOption, boolean highRes) {
        return levels > 0 && mipMapsOption && !highRes;
    }

    static int maxLevel(int levels) {
        return levels - 1;
    }

    /** Render thread only: what each live texture object was last set to. A dropped texture's entry goes with it. */
    private static final java.util.WeakHashMap<Object, Long> levelSet = new java.util.WeakHashMap<>();

    /** True when this texture object, under this GL name, has not had this level set yet; remembers it. */
    static boolean firstTime(Object texture, int glName, int level) {
        Long now = (long) glName << 32 | level;
        return !now.equals(levelSet.put(texture, now));
    }

    /** Render thread, before stock's glGenerateMipmap: the texture's chain stops at mipLevels - 1. */
    static void mipBeforeGenerate(FBORenderChunk rc) {
        if (Cfg.MIP_LEVELS <= 0 || rc.tex == null) return;
        if (!mipApplies(Cfg.MIP_LEVELS, DebugOptions.instance.fboRenderChunk.mipMaps.getValue(), rc.highRes)) return;
        if (!firstTime(rc.tex, rc.tex.getID(), maxLevel(Cfg.MIP_LEVELS))) return;   // a texture parameter lasts as long as the texture
        rc.tex.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel(Cfg.MIP_LEVELS));
    }

    /**
     * F3 renderChunkTopUp: which pool to fill and by how much. The first size that is short gets min(perFrame, target - free) new chunks and
     * the other waits: +n for the first size, -n for the second, 0 for none.
     */
    static int topUpCount(int free1, int free2, int target, int perFrame) {
        if (target <= 0) return 0;
        int per = Math.max(1, perFrame);
        if (free1 < target) return Math.min(per, target - free1);
        if (free2 < target) return -Math.min(per, target - free2);
        return 0;
    }

    /**
     * F4 zoomRetain: whether a chunk level's bounds (screen pixels at the current zoom) overlap the screen as the widest zoom would show it,
     * widened by one chunk. The bounds are scaled about the screen centre by zoomWide / zoomCur.
     */
    static boolean keepRect(float rx, float ry, float rw, float rh, float sw, float sh, float zoomCur, float zoomWide) {
        if (zoomCur <= 0 || zoomWide <= 0) return false;
        // R5 variant b: the screen is mapped back into the level's own unscaled frame (inv = 1 / s), where the margin is one unscaled width
        double inv = (double) zoomCur / zoomWide;
        return axisKept(rx, rw, sw, inv) && axisKept(ry, rh, sh, inv);
    }

    private static boolean axisKept(float p, float w, float size, double inv) {
        double c = size / 2.0;
        double low = c - c * inv, high = c + (size - c) * inv;
        return p + 2.0 * w > low && p - w < high;
    }

    /** The returned-level budget for a frame: starts at 4, halves after a slow frame, grows by 2 under 3/4 of the limit, kept in 4..max. */
    static int planBudget(int last, float lastFrameMs, int frameMs, int max) {
        int hi = Math.max(4, max);
        int n = last < 4 ? 4 : last;
        if (lastFrameMs > frameMs) n = n / 2;
        else if (lastFrameMs < frameMs * 0.75f) n += 2;
        return Math.max(4, Math.min(hi, n));
    }

    /** Indices of the n smallest distances, nearest first (ties by index). R5 variant b: a bounded insertion array, no boxing or full sort. */
    static int[] planNearest(double[] dist, int n) {
        int k = Math.min(n, dist.length);
        if (k <= 0) return new int[0];
        int[] best = new int[k];
        int size = 0;
        for (int i = 0; i < dist.length; i++) {
            double d = dist[i];
            if (size == k && !(d < dist[best[k - 1]])) continue;
            int j = size < k ? size++ : k - 1;
            while (j > 0 && dist[best[j - 1]] > d) { best[j] = best[j - 1]; j--; }
            best[j] = i;
        }
        return best;
    }

    /** Dirt that bakes at once while a returned level waits: object, item, body and obscuring changes and a texture never drawn. */
    static final long URGENT = FBORenderChunk.DIRTY_CORPSE | FBORenderChunk.DIRTY_OBJECT_ADD | FBORenderChunk.DIRTY_OBJECT_REMOVE | FBORenderChunk.DIRTY_OBJECT_MODIFY
        | FBORenderChunk.DIRTY_ITEM_ADD | FBORenderChunk.DIRTY_ITEM_REMOVE | FBORenderChunk.DIRTY_ITEM_MODIFY | FBORenderChunk.DIRTY_OBSCURING | FBORenderChunk.DIRTY_CREATE;
}

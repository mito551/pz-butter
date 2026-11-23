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

    static int mipLevels;

    static void init() {
        ChunkPatches.bloodFadeGuard.arm();
        mipLevels = Settings.num("bakeMipLevels", 0, 0, 12);
        ChunkPatches.mipGuard.on = Settings.enabled && mipLevels > 0;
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

    /** Render thread, before stock's glGenerateMipmap: the texture's chain stops at mipLevels - 1. */
    static void mipBeforeGenerate(FBORenderChunk rc) {
        if (mipLevels <= 0 || rc.tex == null) return;
        if (!mipApplies(mipLevels, DebugOptions.instance.fboRenderChunk.mipMaps.getValue(), rc.highRes)) return;
        rc.tex.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel(mipLevels));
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
        float s = zoomWide / zoomCur;
        float cx = (rx + rw / 2 - sw / 2) * s + sw / 2, cy = (ry + rh / 2 - sh / 2) * s + sh / 2;
        float hw = rw * s / 2, hh = rh * s / 2;
        float mw = rw * s, mh = rh * s;   // one chunk of margin
        return cx + hw + mw > 0 && cx - hw - mw < sw && cy + hh + mh > 0 && cy - hh - mh < sh;
    }

    /** The returned-level budget for a frame: starts at 4, halves after a slow frame, grows by 2 under 3/4 of the limit, kept in 4..max. */
    static int planBudget(int last, float lastFrameMs, int frameMs, int max) {
        int hi = Math.max(4, max);
        int n = last < 4 ? 4 : last;
        if (lastFrameMs > frameMs) n = n / 2;
        else if (lastFrameMs < frameMs * 0.75f) n += 2;
        return Math.max(4, Math.min(hi, n));
    }

    /** Indices of the n smallest distances, nearest first (ties by index). */
    static int[] planNearest(double[] dist, int n) {
        Integer[] ix = new Integer[dist.length];
        for (int i = 0; i < ix.length; i++) ix[i] = i;
        java.util.Arrays.sort(ix, (a, b) -> dist[a] != dist[b] ? Double.compare(dist[a], dist[b]) : Integer.compare(a, b));
        int[] out = new int[Math.min(n, ix.length)];
        for (int i = 0; i < out.length; i++) out[i] = ix[i];
        return out;
    }

    /** Dirt that bakes at once while a returned level waits: object, item and obscuring changes and a texture never drawn. */
    static final long URGENT = FBORenderChunk.DIRTY_OBJECT_ADD | FBORenderChunk.DIRTY_OBJECT_REMOVE | FBORenderChunk.DIRTY_OBJECT_MODIFY
        | FBORenderChunk.DIRTY_ITEM_ADD | FBORenderChunk.DIRTY_ITEM_REMOVE | FBORenderChunk.DIRTY_ITEM_MODIFY | FBORenderChunk.DIRTY_OBSCURING | FBORenderChunk.DIRTY_CREATE;
}

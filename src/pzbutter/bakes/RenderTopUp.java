package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.HashMap;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * F3 renderChunkTopUp: at the start of FBORenderCell.checkNewlyOnScreenChunks, up to renderChunkTopUpPerFrame render chunks are made for the first
 * of the two pool sizes (one and two levels at the current zoom) that holds fewer than renderChunkTopUp free ones: textures made here, GL objects
 * queued to the render thread, the chunk put at the bottom of its size's pool so it is handed out last.
 */
public final class RenderTopUp {
    private RenderTopUp() {}

    static int target, perFrame = 2;
    static long made;
    private static VarHandle storeH, indexH;
    private static boolean broken;

    static void init() {
        target = Settings.num("renderChunkTopUp");
        perFrame = 2;
        broken = false;
    }

    /** Test seams. */
    interface Pool {
        int free(int h);
        void make(int w, int h);
    }
    static Pool pool = new Pool() {
        @SuppressWarnings("unchecked")
        HashMap<Integer, ArrayList<FBORenderChunk>> store(FBORenderChunkManager m) { return (HashMap<Integer, ArrayList<FBORenderChunk>>) storeH.get(m); }
        public int free(int h) {
            var l = store(FBORenderChunkManager.instance).get(h);
            return l == null ? 0 : l.size();
        }
        public void make(int w, int h) {
            var m = FBORenderChunkManager.instance;
            var rc = new FBORenderChunk();
            rc.w = w; rc.h = h;
            rc.index = (int) indexH.get(m);
            indexH.set(m, rc.index + 1);
            rc.preInit();
            zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(rc::init);
            store(m).computeIfAbsent(h, k -> new ArrayList<>()).add(0, rc);
        }
    };
    static java.util.function.Function<Float, int[]> sizer = RenderTopUp::sizes;
    static java.util.function.Supplier<Float> zoom = () -> zombie.core.Core.getInstance().getZoom(0);

    private static float cachedZoom = Float.NaN;
    private static final int[] cachedSizes = new int[4];

    /** The sizes of a one-level and a two-level chunk at a zoom: {w1, h1, w2, h2}. */
    static int[] sizes(float zoom) {
        if (zoom != cachedZoom) {
            cachedSizes[0] = FBORenderLevels.calculateTextureWidthForLevels(0, 0, zoom);
            cachedSizes[1] = FBORenderLevels.calculateTextureHeightForLevels(0, 0, zoom);
            cachedSizes[2] = FBORenderLevels.calculateTextureWidthForLevels(0, 1, zoom);
            cachedSizes[3] = FBORenderLevels.calculateTextureHeightForLevels(0, 1, zoom);
            cachedZoom = zoom;
        }
        return cachedSizes;
    }

    /** One frame's top-up; returns the chunks made. */
    static int step(float z) {
        int[] s = sizer.apply(z);
        int n = BakeMisc.topUpCount(pool.free(s[1]), pool.free(s[3]), target, perFrame);
        if (n == 0) return 0;
        int w = n > 0 ? s[0] : s[2], h = n > 0 ? s[1] : s[3];
        for (int i = 0; i < Math.abs(n); i++) pool.make(w, h);
        made += Math.abs(n);
        return Math.abs(n);
    }

    /** FBORenderCell.checkNewlyOnScreenChunks, first thing. */
    public static void tick(int player) {
        try {
            if (target <= 0 || broken || player != 0) return;
            if (storeH == null) {
                storeH = Game.field(FBORenderChunkManager.class, "sizeChunkStore", HashMap.class);
                indexH = Game.field(FBORenderChunkManager.class, "rcIndex", int.class);
                if (storeH == null || indexH == null) { broken = true; return; }
            }
            if (FBORenderChunkManager.instance == null) return;
            step(zoom.get());
        } catch (Throwable t) {
            broken = true;
            Log.say("render chunk top-up off: " + t);
        }
    }
}

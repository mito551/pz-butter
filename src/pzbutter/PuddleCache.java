package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.WeakHashMap;

/**
 * G1 puddleCache: the wet-ground pass of FBORenderCell.renderPuddles walks every square of every on-screen chunk level every frame. Here a chunk
 * level's packed puddle vertices (32 floats a square, the layout of IsoPuddles$RenderData.addSquare) are built once and kept; each frame the block is
 * copied into the shared render data and the inputs that move are patched: the four vertex lights, the camera's sub-pixel jiggle on x and y, and the
 * depth that follows the jiggle. A batch is built again when its square list changes size, its level's cutaway mask changes, a bake clears it, or its
 * staggered expiry passes (puddleCacheFrames). The squares' own on-screen test is left to the GPU's clipping.
 */
public final class PuddleCache {
    private PuddleCache() {}

    static volatile boolean on;
    static int frames = 60;
    private static volatile boolean broken;

    static void init() {
        on = Settings.flag("puddleCache");
        frames = Settings.num("puddleCacheFrames", 60, 1, 600);
    }

    // ---- pure ----

    /** The batch is built again: its list changed size, its cutaway mask changed, a bake cleared it, or its expiry frame came. */
    static boolean rebuild(int size, int prevSize, long cutMask, long prevMask, boolean bakeDirty, long frame, long expiry) {
        return bakeDirty || size != prevSize || cutMask != prevMask || frame >= expiry;
    }

    /** The frame a batch built now expires: between half and all of the interval, spread by the chunk and level so rebuilds do not land together. */
    static long expiry(long frame, int interval, int wx, int wy, int z) {
        int half = Math.max(1, interval / 2);
        int h = (wx * 73856093) ^ (wy * 19349663) ^ (z * 83492791);
        h ^= h >>> 15;
        return frame + half + Math.floorMod(h, interval - half + 1);
    }

    /** PZMath.fastfloor. */
    static int ff(float f) {
        int i = (int) f;
        return f < i ? i - 1 : i;
    }

    /** What a frame's patch reads: the player camera's jiggle, the camera character's tile, the render options. */
    static final class Fr {
        float jx, jy, jsx, jsy;
        float charX, charY;
        boolean caching, noLight;
    }

    /** One chunk level's kept squares. */
    static final class Batch {
        int n, size;
        zombie.iso.IsoGridSquare[] sqs = new zombie.iso.IsoGridSquare[0];
        long cutMask, expiry;
        boolean dirty = true;
        int wx, wy;
        zombie.iso.IsoPuddlesGeometry[] geos = new zombie.iso.IsoPuddlesGeometry[0];
        float[][] xs, ys;
        int[][] colors;
        int[] sx, sy, sz;
        float[] block = new float[0];
        // the state the depth slots were last computed for
        boolean depthValid;
        int dCamCX, dCamCY;
        float dJsx, dJsy;
        boolean dCaching;
        // puddleVbo: the frozen block the GPU copy is made from, its version, the lights it holds, and the render thread's buffer
        float[] snap;
        int version;
        int[] lastCol;
        boolean snapNoLight;
        Object gpu;
    }

    /**
     * Fills the block's moving slots, in the order and with the arithmetic of RenderData.addSquare: x, y with the jiggle, the light, the depth (and the
     * x and y shift the chunk-texture mode gives a square on a chunk's west edge). Seam tiles are not part of this pass.
     */
    /**
     * The depth slots were last computed for another camera chunk, square jiggle or render mode. The camera tile inside a
     * chunk does not count: IsoDepthHelper.getSquareDepthData divides it by 8 and floors before any use, and
     * getChunkDepthData takes the chunk.
     */
    static boolean depthStale(Batch b, Fr f) {
        return !b.depthValid || b.dCamCX != ff(f.charX / 8.0f) || b.dCamCY != ff(f.charY / 8.0f)
            || b.dJsx != f.jsx || b.dJsy != f.jsy || b.dCaching != f.caching;
    }

    static void patch(Batch b, Fr f, int lightPlayer) {
        int camX = ff(f.charX), camY = ff(f.charY), camCX = ff(f.charX / 8.0f), camCY = ff(f.charY / 8.0f);
        boolean depth = depthStale(b, f);
        int n = b.n;
        float[] d = b.block;
        if (lightPlayer >= 0) for (int i = 0; i < n; i++) b.geos[i].updateLighting(lightPlayer);
        // three passes, the shape R5 round G measured over the one-loop form (about 2x faster, identical bits)
        final float nl = Float.intBitsToFloat(-1);
        for (int s = n - 1; s >= 0; s--) {
            float[] xr = b.xs[s], yr = b.ys[s];
            int[] cr = b.colors[s];
            for (int v = 0; v < 4; v++) {
                int idx = ((s << 2) + v) << 3;
                d[idx + 4] = xr[v] + f.jx;
                d[idx + 5] = yr[v] + f.jy;
                d[idx + 6] = f.noLight ? nl : Float.intBitsToFloat(cr[v]);
            }
        }
        if (depth) {
            for (int s = n - 1; s >= 0; s--) {
                final float sxf = (float) b.sx[s], syf = (float) b.sy[s], szf = (float) b.sz[s];
                for (int v = 0; v < 4; v++) {
                    int idx = ((s << 2) + v) << 3;
                    float fx = (float) (v >> 1) + f.jsx;
                    float fy = (float) (((v + 1) >> 1) & 1) + f.jsy;
                    float z = PuddleDepth.square(camX, camY, sxf + fx, syf + fy, szf) - 1.0E-4f;
                    if (f.caching) z = z - PuddleDepth.chunk(camCX, camCY, b.wx, b.wy, b.sz[s]);
                    d[idx + 7] = z;
                }
            }
        }
        if (f.caching) {
            for (int s = n - 1; s >= 0; s--) {
                if (Math.floorMod(b.sx[s], 8) != 0) continue;
                for (int v = 0; v < 4; v++) {
                    if ((float) (v >> 1) + f.jsx == 0.0f) {
                        int idx = ((s << 2) + v) << 3;
                        d[idx + 4] -= 2.0f;
                        d[idx + 5] -= 1.0f;
                    }
                }
            }
        }
        if (depth) {
            b.depthValid = true;
            b.dCamCX = camCX; b.dCamCY = camCY;
            b.dJsx = f.jsx; b.dJsy = f.jsy; b.dCaching = f.caching;
        }
    }

    // ---- per-chunk-level store ----

    private static final WeakHashMap<Object, Batch[]> STORE = new WeakHashMap<>();
    private static final int LEVELS = 64;
    private static long frame;

    static Batch batch(Object levels, int z) {
        Batch[] a = STORE.computeIfAbsent(levels, k -> new Batch[LEVELS]);
        Batch b = a[z];
        if (b == null) a[z] = b = new Batch();
        return b;
    }

    static int batches() {
        int n = 0;
        for (Batch[] a : STORE.values()) for (Batch b : a) if (b != null) n++;
        return n;
    }

    /** FBORenderLevels.clearCachedSquares(level): the bake clears the square lists (a level pair shares them); the batches are built again. */
    public static void invalidate(Object levels, int level) {
        try {
            Batch[] a = STORE.get(levels);
            if (a == null) return;
            int lo = level & ~1;
            for (int z = lo; z <= lo + 1; z++) if (z >= 0 && z < LEVELS && a[z] != null) a[z].dirty = true;
        } catch (Throwable t) {
            broken = true;
        }
    }

    /** A recycled chunk: every batch of its render levels goes. */
    public static void chunkReused(Object levels) {
        STORE.remove(levels);
    }

    /** World exit. */
    static void reset() {
        STORE.clear();
        frame = 0;
        PuddleVbo.reset();
        broken = false;
    }

    // ---- the game's render data, through handles ----

    private static VarHandle RD_NUM, RD_CAP, RD_DATA, RD_SPL, PD_RENDER, G_PDNE, G_PDNW, G_PDA, G_PNON, G_X, G_Y, G_COLOR, G_SQUARE;
    private static boolean ready;

    static boolean ready() { return ready; }

    static void bind() {
        try {
            var rd = Class.forName("zombie.iso.IsoPuddles$RenderData");
            var lk = MethodHandles.privateLookupIn(rd, MethodHandles.lookup());
            RD_NUM = lk.findVarHandle(rd, "numSquares", int.class);
            RD_CAP = lk.findVarHandle(rd, "capacity", int.class);
            RD_DATA = lk.findVarHandle(rd, "data", float[].class);
            RD_SPL = lk.findVarHandle(rd, "squaresPerLevel", int[].class);
            var pl = MethodHandles.privateLookupIn(zombie.iso.IsoPuddles.class, MethodHandles.lookup());
            PD_RENDER = pl.findVarHandle(zombie.iso.IsoPuddles.class, "renderData", rd.arrayType().arrayType());
            var gl = MethodHandles.privateLookupIn(zombie.iso.IsoPuddlesGeometry.class, MethodHandles.lookup());
            var g = zombie.iso.IsoPuddlesGeometry.class;
            G_PDNE = gl.findVarHandle(g, "pdne", float[].class);
            G_PDNW = gl.findVarHandle(g, "pdnw", float[].class);
            G_PDA = gl.findVarHandle(g, "pda", float[].class);
            G_PNON = gl.findVarHandle(g, "pnon", float[].class);
            G_X = gl.findVarHandle(g, "x", float[].class);
            G_Y = gl.findVarHandle(g, "y", float[].class);
            G_COLOR = gl.findVarHandle(g, "color", int[].class);
            G_SQUARE = gl.findVarHandle(g, "square", zombie.iso.IsoGridSquare.class);
            ready = true;
        } catch (Throwable t) {
            ready = false;
            Log.say("puddle cache: not used (" + t + ")");
        }
    }

    /** Appends n packed squares to the shared render data as the stock growth does (capacity in steps of 128). */
    static void append(Object rd, float[] block, int n, int z) {
        int ns = (int) RD_NUM.get(rd), cap = (int) RD_CAP.get(rd);
        float[] data = (float[]) RD_DATA.get(rd);
        if (data == null) { data = new float[cap * 32]; RD_DATA.set(rd, data); }
        int need = ns + n;
        if (need > cap) {
            while (cap < need) cap += 128;
            data = Arrays.copyOf(data, cap * 32);
            RD_CAP.set(rd, cap);
            RD_DATA.set(rd, data);
        }
        System.arraycopy(block, 0, data, ns * 32, n * 32);
        RD_NUM.set(rd, need);
        ((int[]) RD_SPL.get(rd))[z + 32] += n;
    }

    // ---- hook ----

    /**
     * FBORenderCell.renderPuddles, after the guards and the top level are known: true when the pass is done here, false to run the stock loop.
     * A failure puts back what was appended, turns the cache off for the session and lets the stock loop run.
     */
    public static boolean render(ArrayList<?> chunks, int player, int maxZ) {
        if (!on || broken || frames <= 1 || !FastTransform.applied.contains("puddleCache|zombie/iso/fboRenderChunk/FBORenderLevels")) return false;
        Object rd = null;
        try {
            if (!ready) { bind(); if (!ready) { broken = true; return false; } }
            var st = zombie.iso.IsoCamera.frameState;
            var cam = zombie.iso.IsoCamera.cameras[st.playerIndex];
            var puddles = zombie.iso.IsoPuddles.getInstance();
            rd = ((Object[]) ((Object[]) PD_RENDER.get(puddles))[zombie.core.SpriteRenderer.instance.getMainStateIndex()])[st.playerIndex];
            Fr f = new Fr();
            f.jx = cam.fixJigglyModelsX * cam.zoom;
            f.jy = cam.fixJigglyModelsY * cam.zoom;
            f.jsx = cam.fixJigglyModelsSquareX;
            f.jsy = cam.fixJigglyModelsSquareY;
            f.charX = st.camCharacterX;
            f.charY = st.camCharacterY;
            f.caching = zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.isCaching();
            f.noLight = zombie.debug.DebugOptions.instance.fboRenderChunk.nolighting.getValue();
            frame++;
            int mainState = zombie.core.SpriteRenderer.instance.getMainStateIndex();
            PuddleVbo.Plan plan = PuddleVbo.begin(mainState, st.playerIndex);
            Fr still = null;
            if (plan != null) { still = new Fr(); still.jsx = f.jsx; still.jsy = f.jsy; still.charX = f.charX; still.charY = f.charY; still.caching = f.caching; still.noLight = f.noLight; plan.jx = f.jx; plan.jy = f.jy; }
            for (int z = 0; z <= maxZ && z < LEVELS; z++) {
                if (!levelOk(puddles, z)) continue;
                int start = (int) RD_NUM.get(rd);
                for (int ci = 0; ci < chunks.size(); ci++) {
                    var ch = (zombie.iso.IsoChunk) chunks.get(ci);
                    if (z < ch.minLevel || z > ch.maxLevel) continue;
                    var lv = ch.getRenderLevels(player);
                    if (!lv.isOnScreen(z)) continue;
                    List<zombie.iso.IsoGridSquare> list = lv.getCachedSquares_Puddles(z);
                    if (list.isEmpty()) continue;
                    var cut = ch.getCutawayDataForLevel(z);
                    long mask = cutMask(cut, player);
                    Batch b = batch(lv, z);
                    if (rebuild(list.size(), b.size, mask, b.cutMask, b.dirty || moved(b), frame, b.expiry)) build(b, list, cut, player, z, ch.wx, ch.wy, mask);
                    if (b.n == 0) continue;
                    if (plan != null) { plan.level(PuddleVbo.seg(b, still, st.playerIndex)); continue; }
                    patch(b, f, f.noLight ? -1 : st.playerIndex);
                    append(rd, b.block, b.n, z);
                }
                if (plan != null) {
                    int virtualStart = plan.endLevel();
                    if (virtualStart >= 0) zombie.core.SpriteRenderer.instance.drawPuddles(st.playerIndex, z, virtualStart, plan.lastCount);
                    continue;
                }
                int count = (int) RD_NUM.get(rd) - start;
                if (count > 0) zombie.core.SpriteRenderer.instance.drawPuddles(st.playerIndex, z, start, count);
            }
            if (plan != null) PuddleVbo.publish(mainState, st.playerIndex, plan);
            return true;
        } catch (Throwable t) {
            broken = true;
            PuddleVbo.fail();
            Log.say("puddle cache: stopped (" + t + ")");
            return false;
        }
    }

    /**
     * A recycled chunk's squares give their puddle geometry back to the game's pool (square set to null, the object handed on) before the next bake
     * clears the lists: a kept geometry that no longer belongs to its square must not be drawn or lit.
     */
    static boolean moved(Batch b) {
        try {
            for (int i = 0; i < b.n; i++) if (b.sqs.length == b.n && G_SQUARE.get(b.geos[i]) != b.sqs[i]) return true;
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    /** IsoPuddles.render's own early-outs for one level. */
    static boolean levelOk(zombie.iso.IsoPuddles p, int z) {
        if (!zombie.debug.DebugOptions.instance.weather.waterPuddles.getValue()) return false;
        if (!p.getShaderEnable() || !zombie.core.Core.getInstance().getUseShaders()) return false;
        int perf = zombie.core.Core.getInstance().getPerfPuddles();
        if (perf == 3 || (z > 0 && perf > 0)) return false;
        return !((double) p.getWetGroundFinalValue() == 0.0 && (double) p.getPuddlesSizeFinalValue() == 0.0);
    }

    private static long cutMask(zombie.iso.fboRenderChunk.FBORenderCutaways.ChunkLevelData cut, int player) {
        byte[] flags = cut.squareFlags[player];
        long m = 0;
        for (int i = 0; i < 64; i++) if ((flags[i] & 1) != 0) m |= 1L << i;
        return m;
    }

    /** The stock filter of renderPuddles for one chunk level, minus the squares' on-screen test, then the block's fixed slots. */
    private static void build(Batch b, List<zombie.iso.IsoGridSquare> list, zombie.iso.fboRenderChunk.FBORenderCutaways.ChunkLevelData cut, int player, int z, int wx, int wy, long mask) {
        int cap = list.size();
        var geos = new zombie.iso.IsoPuddlesGeometry[cap];
        int n = 0;
        for (int i = 0; i < cap; i++) {
            var sq = list.get(i);
            if (sq.getZ() != z || !cut.shouldRenderSquare(player, sq)) continue;
            var floor = sq.getFloor();
            if (floor == null) continue;
            if (zombie.core.PerformanceSettings.puddlesQuality < 2
                && floor.getRenderInfo(player).layer == zombie.iso.fboRenderChunk.ObjectRenderLayer.TranslucentFloor) continue;
            var g = sq.getPuddles();
            if (g == null || !g.shouldRender()) continue;
            geos[n++] = g;
        }
        b.n = n;
        b.size = cap;
        b.cutMask = mask;
        b.dirty = false;
        b.wx = wx;
        b.wy = wy;
        b.geos = Arrays.copyOf(geos, n);
        b.sqs = new zombie.iso.IsoGridSquare[n];
        b.xs = new float[n][];
        b.ys = new float[n][];
        b.colors = new int[n][];
        b.sx = new int[n];
        b.sy = new int[n];
        b.sz = new int[n];
        b.block = new float[n * 32];
        b.depthValid = false;
        b.snap = null;
        b.lastCol = null;
        for (int i = 0; i < n; i++) {
            var g = b.geos[i];
            fixed(b, i, (float[]) G_PDNE.get(g), (float[]) G_PDNW.get(g), (float[]) G_PDA.get(g), (float[]) G_PNON.get(g),
                (float[]) G_X.get(g), (float[]) G_Y.get(g), (int[]) G_COLOR.get(g), (zombie.iso.IsoGridSquare) G_SQUARE.get(g));
        }
        b.expiry = expiry(frame, frames, wx, wy, z);
    }

    /** Square i of the batch: its arrays and tile, and the four vertices' fixed slots (0 to 3) in the block. */
    static void fixed(Batch b, int i, float[] pdne, float[] pdnw, float[] pda, float[] pnon, float[] x, float[] y, int[] color, zombie.iso.IsoGridSquare sq) {
        b.xs[i] = x; b.ys[i] = y; b.colors[i] = color;
        if (b.sqs.length == b.n) b.sqs[i] = sq;
        b.sx[i] = sq.x; b.sy[i] = sq.y; b.sz[i] = sq.z;
        for (int v = 0; v < 4; v++) {
            int at = i * 32 + v * 8;
            b.block[at] = pdne[v]; b.block[at + 1] = pdnw[v]; b.block[at + 2] = pda[v]; b.block[at + 3] = pnon[v];
        }
    }
}

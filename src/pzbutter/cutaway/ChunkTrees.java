package pzbutter;

import java.util.HashMap;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.iso.objects.IsoTree;
import java.util.ArrayList;

/**
 * Plan 6 tree layer (Task 1): treesInChunkTexture and driveTreeCutaway. The holders in ChunkPatches call the shims
 * here; the pure cores are tested in ChunkTest.
 */
final class ChunkTrees {
    private ChunkTrees() {}

    // true: stock 42.21 (driving cuts). Set from driveTreeCutaway in init; the cutaway shim only runs when it is false.
    static volatile boolean stockDriving = true;

    static int maxPerSec;

    static void init() {
        ChunkPatches.treeBakeGuard.arm();
        stockDriving = Settings.flag("driveTreeCutaway");
        ChunkPatches.driveCutGuard.on = Settings.enabled && !stockDriving;
        maxPerSec = Settings.num("treeBakeMaxChunksPerSec");
        ChunkPatches.treeRateGuard.on = ChunkPatches.treeBakeGuard.on && maxPerSec > 0;
        marks.clear();
        follows.clear();
        arrivals.clear();
        rate = new Rate();
    }

    /** Stock answer when the tree bake is off; with it on, a tree is per frame only in a chunk marked for it. */
    static boolean treePerFrame(boolean isTree, boolean bakeTrees, boolean chunkMarked) {
        return bakeTrees ? isTree && chunkMarked : isTree;
    }

    /** Stock asks the stencil when cutting, or when the tree is on or south-east of the camera square. */
    /**
     * F6 treeRebakeLazy: whether a tree's flip dirties its chunk level at once. Only a tree that was in the bake and no longer is (translucent,
     * mid-fade or otherwise unbakeable) does; fade starts and ends that leave the membership as it was do not.
     */
    static boolean dirtyOnFlip(boolean wasBaked, boolean nowBakeable, boolean fading, boolean membershipChanged) {
        return membershipChanged && wasBaked && !(nowBakeable && !fading);
    }

    /** A tree back in the bake is not baked in at once: it is drawn per frame until the next check. */
    static boolean lingers(boolean wasBaked, boolean nowBakeable, boolean fading) {
        return !wasBaked && nowBakeable && !fading;
    }

    /**
     * F7 treeCutawayReach: whether a tree's sprite box (the game's isInStencil box around the square's screen position: x +- 64, y - 192 .. y + 64)
     * comes within margin pixels of a marked box {x1, y1, x2, y2} of one cutaway mask.
     */
    static boolean reaches(float sx, float sy, int[][] marked, int margin) {
        for (int[] b : marked)
            if (sx + 64 + margin > b[0] && sx - 64 - margin < b[2] && sy + 64 + margin > b[1] && sy - 192 - margin < b[3]) return true;
        return false;
    }

    /** The marked texels' box of a mask given its alpha plane (0..255, row major): alpha above the game's 0.1 alpha test marks a texel; null when none. */
    static int[] markedBox(byte[] alpha, int w, int h) {
        int x1 = w, y1 = h, x2 = -1, y2 = -1;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if ((alpha[y * w + x] & 0xFF) > 25) { if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y; }
        return x2 < 0 ? null : new int[] {x1, y1, x2 + 1, y2 + 1};
    }

    static boolean testStencil(boolean cut, int sqX, int sqY, int camX, int camY, boolean camSquare) {
        return cut || (sqX >= camX && sqY >= camY && camSquare);
    }

    /** Stock 42.21: aiming or driving cuts. The 42.20 rule (rule4221 false): aiming only. */
    static boolean cutForDriving(boolean aimKey, boolean inVehicle, boolean rule4221) {
        return aimKey || (rule4221 && inVehicle);
    }

    // ---- treeBakeMaxChunksPerSec (Task 8) ----

    /**
     * Chunks whose trees stay per frame for now (new textures are arriving fast). Keyed by the chunk's world position
     * ({@link ChunkPatches#chunkKey}): IsoChunk instances are pooled and reused by later chunk lives, so an instance-keyed
     * entry would bleed into a chunk at another position. The value is the instance last seen there (weak: only the
     * release walk reads it, and it is dropped at the next release or init). Game thread only.
     */
    private static final HashMap<Long, java.lang.ref.WeakReference<IsoChunk>> marks = new HashMap<>();
    private static Rate rate = new Rate();
    /** When each position's last arrival was counted (position keyed like {@code marks}; game thread only). */
    private static final HashMap<Long, Long> arrivals = new HashMap<>();
    /** Position-keyed maps are not weakly held: caps plus a 5 s age sweep in {@link #release} keep them bounded. */
    private static final int ARRIVALS_CAP = 4096, FOLLOWS_CAP = 1024;

    /** Arrivals of new chunk textures over the last second, in ten 100 ms buckets. */
    static final class Rate {
        private static final long BUCKET_NS = 100_000_000L;
        private final long[] stamp = new long[10];   // bucket number (time / 100 ms) held in each slot; -1 = empty
        private final int[] count = new int[10];
        /** When the rate last fell to the limit (and stayed there); -1 while above it or before the first look. */
        long quietSinceNs = -1;

        Rate() { java.util.Arrays.fill(stamp, -1); }

        void add(long nowNs) {
            long b = Math.floorDiv(nowNs, BUCKET_NS);
            int s = (int) Math.floorMod(b, 10L);
            if (stamp[s] != b) { stamp[s] = b; count[s] = 0; }
            count[s]++;
        }

        int perSecond(long nowNs) {
            long b = Math.floorDiv(nowNs, BUCKET_NS);
            int n = 0;
            for (int s = 0; s < 10; s++) if (stamp[s] > b - 10 && stamp[s] <= b) n += count[s];
            return n;
        }

        /** Looks at the rate once a frame: quiet begins when it is at most {@code max}, and ends when it is above it. */
        void update(long nowNs, int max) {
            if (perSecond(nowNs) <= max) { if (quietSinceNs < 0) quietSinceNs = nowNs; }
            else quietSinceNs = -1;
        }
    }

    /** New textures arrive too fast: this chunk's trees stay per frame. */
    static boolean markNew(int rate, int max) { return max > 0 && rate > max; }

    /** The rate has stayed at the limit or below for a second: re-bake the marked chunks with their trees. */
    static boolean releaseNow(int rate, int max, long quietSinceNs, long nowNs) {
        return rate <= max && quietSinceNs >= 0 && nowNs - quietSinceNs >= 1_000_000_000L;
    }

    static boolean isMarked(IsoChunk c) { return c != null && marks.containsKey(ChunkPatches.chunkKey(c.wx, c.wy)); }

    /** Trees of a marked chunk stay per frame (the chunk of the tree's square). */
    static boolean marked(Object obj) {
        if (marks.isEmpty() || !(obj instanceof IsoObject o)) return false;
        IsoGridSquare sq = o.square;
        return sq != null && sq.chunk != null && marks.containsKey(ChunkPatches.chunkKey(sq.chunk.wx, sq.chunk.wy));
    }

    /**
     * FBORenderChunkManager.beginRenderChunkLevel entry, before the planner: a dirty pair whose texture was never drawn is an
     * arrival (counted once, at the pair's first level). While the rate is over the limit the chunk of a pair that holds level 0
     * is marked, and its first bake (this frame, right after this call) leaves its trees per frame.
     */
    static void atGate(IsoChunk chunk, int level, float zoom) {
        int p = IsoCamera.frameState.playerIndex;
        FBORenderLevels levels = chunk.getRenderLevels(p);
        if (level != levels.getMinLevel(level) || !levels.isDirty(level, zoom)) return;
        FBORenderChunk fbo = levels.getFBOForLevel(level, zoom);
        if (fbo != null && fbo.isInit) return;
        atGateArrival(chunk, level, System.nanoTime());
    }

    static void atGate(IsoChunk chunk, int level, float zoom, int p, long nowNs) {
        FBORenderLevels levels = chunk.getRenderLevels(p);
        if (level != levels.getMinLevel(level) || !levels.isDirty(level, zoom)) return;
        FBORenderChunk fbo = levels.getFBOForLevel(level, zoom);
        if (fbo != null && fbo.isInit) return;
        atGateArrival(chunk, level, nowNs);
    }

    private static void atGateArrival(IsoChunk chunk, int level, long nowNs) {
        long key = ChunkPatches.chunkKey(chunk.wx, chunk.wy);
        // split screen: every player has a texture of its own, but the chunk arrived once (counted once a second per chunk)
        Long last = arrivals.get(key);
        if (last == null || nowNs - last >= 1_000_000_000L || nowNs < last) { rate.add(nowNs); arrivals.put(key, nowNs); }
        if (BakeHold.slot(level) == BakeHold.slot(0) && markNew(rate.perSecond(nowNs), maxPerSec)) marks.put(key, new java.lang.ref.WeakReference<>(chunk));
    }

    /**
     * Once a frame (player 0's plan): after a quiet second every marked chunk still on screen is re-baked for its trees
     * (DIRTY_TREES; with bakeScheduler these are cutaway-class holds and spread), then all marks go. A chunk that left the
     * screen of any player is just unmarked.
     */
    static void release(int p, long nowNs) {
        rate.update(nowNs, maxPerSec);
        if (arrivals.size() > ARRIVALS_CAP || follows.size() > FOLLOWS_CAP) pruneStale(nowNs);
        if (marks.isEmpty() || !releaseNow(rate.perSecond(nowNs), maxPerSec, rate.quietSinceNs, nowNs)) return;
        ArrayList<java.util.Map.Entry<Long, java.lang.ref.WeakReference<IsoChunk>>> list = new ArrayList<>(marks.entrySet());
        marks.clear();
        for (int i = 0; i < list.size(); i++) {
            IsoChunk c = list.get(i).getValue().get();
            if (c == null || ChunkPatches.chunkKey(c.wx, c.wy) != list.get(i).getKey()) continue;   // pooled into another position
            if (onScreenForAny(c)) invalidateTrees(c, IsoTree::getRenderSquare);
        }
    }

    /** Drops position entries whose stamps are inert (older than the 1 s window) or whose follow-up should have long run. */
    private static void pruneStale(long nowNs) {
        for (var it = arrivals.entrySet().iterator(); it.hasNext();)
            if (nowNs - it.next().getValue() > 5_000_000_000L) it.remove();
        for (var it = follows.values().iterator(); it.hasNext();)
            if (nowNs - it.next().stampNs > 5_000_000_000L) it.remove();
    }

    private static boolean onScreenForAny(IsoChunk c) {
        for (int q = 0; q < BakeHold.PLAYERS; q++) if (c.getRenderLevels(q).isOnScreen(0)) return true;
        return false;
    }

    /** A corner tree's render-square chunk: its position plus a weak handle on the instance (identity is not trusted: pooling). */
    private static final class Target {
        final int wx, wy;
        final java.lang.ref.WeakReference<IsoChunk> ref;
        Target(IsoChunk c) { wx = c.wx; wy = c.wy; ref = new java.lang.ref.WeakReference<>(c); }
    }

    private static final class Follow {
        final java.util.ArrayList<Target> targets = new java.util.ArrayList<>(2);
        int players = (1 << BakeHold.PLAYERS) - 1;   // players whose bake of the key chunk is still to come
        long stampNs;                                // set by invalidateTrees; swept when the cap is hit (see release)
    }

    /** F9 treeAppend probe: neighbour level-0 re-bakes caused by an edge tree (followBakes) out of the chunk bakes that released a wait (followKeys); logged once a minute. */
    static long followBakes, followKeys, nextFollowLogNs;

    static void followLog(long nowNs) {
        if (nowNs < nextFollowLogNs) return;
        if (nextFollowLogNs != 0 && followBakes > 0) Log.say("treeFollow: " + followBakes + " neighbour re-bakes from edge trees after " + followKeys + " chunk bakes, in the last minute (what treeAppend would save)");
        nextFollowLogNs = nowNs + 60_000_000_000L;
        followBakes = followKeys = 0;
    }

    /** Chunks whose level 0 must be baked again once a marked chunk (the key's position) has baked its own; position keyed. */
    private static final HashMap<Long, Follow> follows = new HashMap<>();

    /**
     * Level 0 of the chunk gets DIRTY_TREES for all four players (IsoChunk.invalidateRenderChunkLevel). Stock draws a jumbo tree
     * into the texture of its getRenderSquare(): the square to the south of a tree at local (0, 7), to the east of one at local
     * (7, 0), which lies in the next chunk, and the bake of its own chunk skips it. That chunk has to be baked again too, but only
     * after this chunk's own bake ({@link #baking}): the next chunk's bake reads the tree's cached render layer
     * (renderMinusFloor(IsoChunk, IsoGridSquare) never recomputes it), and this chunk's bake is what sets it. {@code renderSquare}
     * is IsoTree::getRenderSquare.
     */
    static void invalidateTrees(IsoChunk c, java.util.function.Function<IsoTree, IsoGridSquare> renderSquare) {
        c.invalidateRenderChunkLevel(0, FBORenderChunk.DIRTY_TREES);
        Follow f = null;
        for (int k = 0; k < 2; k++) {
            IsoGridSquare sq = k == 0 ? c.getGridSquare(0, 7, 0) : c.getGridSquare(7, 0, 0);
            if (sq == null) continue;
            Object objs = GridObjects.of(sq);   // PZArrayList or a plain List, depending on the game build
            int n = objs instanceof java.util.ArrayList<?> al ? al.size() : GridObjects.size(objs);
            for (int i = 0; i < n; i++) {
                Object o = objs instanceof java.util.ArrayList<?> al ? al.get(i) : GridObjects.get(objs, i);
                if (!(o instanceof IsoTree t)) continue;
                IsoGridSquare rs = renderSquare.apply(t);
                if (rs == null || rs.chunk == null || rs.chunk == c) continue;
                if (f == null) f = new Follow();
                f.targets.add(new Target(rs.chunk));
            }
        }
        // a new stamp on the same position: the old entry could be a previous life's waiting list
        if (f != null) { f.stampNs = System.nanoTime(); follows.put(ChunkPatches.chunkKey(c.wx, c.wy), f); }
        else follows.remove(ChunkPatches.chunkKey(c.wx, c.wy));
    }

    /**
     * The gate lets a level of {@code chunk} bake now (stock, or the bake hold did not hold it): when that is level 0's pair and
     * the chunk has render-square chunks waiting, they are marked DIRTY_TREES for this player and, with the bake hold on, are
     * never held (a held follow-up would leave the tree missing for several frames). The chunk is baked in the call that
     * follows, so the cached layer they read is the new one. A target that bakes later in the same frame shows the tree at once;
     * one that already passed its gate shows it a frame later.
     */
    static void baking(IsoChunk chunk, int level, float zoom) {
        baking(chunk, level, zoom, IsoCamera.frameState.playerIndex);
    }

    static void baking(IsoChunk chunk, int level, float zoom, int p) {
        if (follows.isEmpty() || p < 0 || p >= BakeHold.PLAYERS) return;
        long key = ChunkPatches.chunkKey(chunk.wx, chunk.wy);
        Follow f = follows.get(key);
        if (f == null || (f.players & (1 << p)) == 0) return;
        FBORenderLevels levels = chunk.getRenderLevels(p);
        if (level != levels.getMinLevel(level) || BakeHold.slot(level) != BakeHold.slot(0) || !levels.isDirty(level, zoom)) return;
        f.players &= ~(1 << p);
        followKeys++;
        for (int i = 0; i < f.targets.size(); i++) {
            Target t = f.targets.get(i);
            IsoChunk tc = t.ref.get();
            if (tc == null || t.wx != tc.wx || t.wy != tc.wy) continue;   // the instance was pooled into another position
            FBORenderLevels tl = tc.getRenderLevels(p);
            tl.invalidateLevel(0, FBORenderChunk.DIRTY_TREES);
            followBakes++;
            if (ChunkPatches.holdGuard.on) BakeHold.state(tc, p, 0).noHold = true;
        }
        if (f.players == 0) follows.remove(key);
        followLog(System.nanoTime());
    }

    /** isTreeRenderedEveryFrame from the tree-bake switch: a tree is per frame only when its chunk is marked. */
    static Boolean everyFrame(Object obj) {
        return treePerFrame(obj instanceof IsoTree, true, marked(obj) || TreeLazy.lingering(obj));
    }

    /**
     * isTranslucentTree from public members (stock offsets 0-152). Boolean.FALSE for a non-tree; null when the tree has
     * no square (stock runs and fails the same way).
     */
    static Boolean translucentTree(Object obj) {
        if (!(obj instanceof IsoTree)) return Boolean.FALSE;
        IsoCamera.FrameState fs = IsoCamera.frameState;
        IsoPlayer pl = IsoPlayer.getPlayer(fs.playerIndex);
        boolean cut = cutForDriving(pl.isAnyAimKeyDown(), pl.getVehicle() != null, stockDriving);
        IsoGridSquare sq = ((IsoObject) obj).square;
        if (sq == null) return null;
        sq.IsOnScreen();   // stock makes this call and drops the result; it may update a cache
        int camX = PZMath.fastfloor(fs.camCharacterX), camY = PZMath.fastfloor(fs.camCharacterY);
        if (!testStencil(cut, sq.x, sq.y, camX, camY, fs.camCharacterSquare != null)) return Boolean.FALSE;
        float sx = sq.cachedScreenX - fs.offX, sy = sq.cachedScreenY - fs.offY;
        return IsoWorld.instance.currentCell.isInStencil(sx, sy);
    }
}

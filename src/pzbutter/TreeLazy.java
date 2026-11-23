package pzbutter;

import java.util.IdentityHashMap;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.objects.IsoTree;

/**
 * F6 treeRebakeLazy (with treesInChunkTexture): FBORenderCell.checkTreeTranslucency flips a tree's translucent and fade flags and stock dirties the
 * tree's chunk level and the neighbour holding its crown on every flip. Here only a tree leaving the bake does. A tree returning to it lingers:
 * it is drawn per frame (isTreeRenderedEveryFrame answers yes) until the next check, which re-bakes its level once.
 */
public final class TreeLazy {
    private TreeLazy() {}

    static volatile boolean on;
    static int lingerMs;
    static long dirtied, skipped;

    static void init() {
        on = Settings.flag("treeRebakeLazy") && Settings.flag("treesInChunkTexture");
        lingerMs = Settings.num("treeRebakeLingerMs", 0, 0, 60000);
        reset();
    }

    /** Test seam: the live "would the bake hold this tree now" answer (not translucent, not fading). */
    interface Live {
        boolean translucent(IsoTree t);
    }
    static Live live = t -> FBORenderCell.instance.isTranslucentTree(t);

    private static final IdentityHashMap<IsoTree, long[]> linger = new IdentityHashMap<>();   // tree -> {expiry ns}
    private static IsoTree snapTree;
    private static boolean snapBaked;
    private static final int CAP = 2048;

    static void reset() { linger.clear(); snapTree = null; dirtied = 0; skipped = 0; }

    public static boolean lingering(Object o) {
        return on && !linger.isEmpty() && o instanceof IsoTree t && linger.containsKey(t);
    }

    static boolean baked(IsoTree t) { return !t.renderFlag && !t.wasFaded && !linger.containsKey(t); }

    /** checkTreeTranslucency, before the flips: the tree's membership in the bake as the last check left it. */
    public static void before(IsoTree t) {
        try {
            if (!on) return;
            snapTree = t;
            snapBaked = baked(t);
        } catch (Throwable e) { fail(e); }
    }

    private static boolean[] now(IsoTree t) {
        boolean fading = t.fadeAlpha < 1f;
        boolean bakeable = !live.translucent(t);
        return new boolean[] {bakeable, fading};
    }

    /** The two stock "changed" writes: the level is dirtied for this tree only when it leaves the bake. */
    public static boolean changed(boolean prev, IsoTree t) {
        try {
            if (!on || snapTree != t) return true;
            boolean[] n = now(t);
            return prev || ChunkTrees.dirtyOnFlip(snapBaked, n[0], n[1], snapBaked != (n[0] && !n[1]));
        } catch (Throwable e) { fail(e); return true; }
    }

    /** The neighbour invalidation: stock's flag, kept only when the tree left the bake; a tree that came back lingers. */
    public static boolean neighbour(boolean flipped, IsoTree t) {
        try {
            if (!on || snapTree != t) return flipped;
            if (!flipped) return false;
            boolean[] n = now(t);
            boolean wasBaked = snapBaked, nowIn = n[0] && !n[1];
            snapTree = null;
            if (ChunkTrees.dirtyOnFlip(wasBaked, n[0], n[1], wasBaked != nowIn)) { dirtied++; linger.remove(t); return true; }
            if (ChunkTrees.lingers(wasBaked, n[0], n[1])) {
                if (linger.size() >= CAP) releaseAll();
                linger.put(t, new long[] {System.nanoTime() + lingerMs * 1_000_000L});
            }
            skipped++;
            return false;
        } catch (Throwable e) { fail(e); return flipped; }
    }

    /** checkChunksWithTrees, first thing: the trees whose linger has run out go back into the bake; their chunk level and the neighbour copy are redrawn. */
    public static void expire(int p) {
        try {
            if (!on || linger.isEmpty()) return;
            long now = System.nanoTime();
            var it = linger.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (e.getValue()[0] > now) continue;
                it.remove();
                IsoTree t = e.getKey();
                IsoGridSquare sq = t.getSquare();
                if (sq == null || sq.chunk == null) continue;
                IsoChunk c = sq.chunk;
                if (p >= 0) c.getRenderLevels(p).invalidateLevel(0, FBORenderChunk.DIRTY_TREES);
                IsoGridSquare rs = t.getRenderSquare();
                if (rs != null && rs != sq) rs.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_TREES);
            }
        } catch (Throwable e) { fail(e); }
    }

    private static boolean warned;
    private static void fail(Throwable t) {
        if (!warned) { warned = true; Log.say("tree lazy rebake off: " + t); }
        on = false;
        releaseAll();
    }

    /** Trees that wait to go back into the bake are redrawn into it now (their levels are dirtied) before the set is forgotten, so none stays invisible. */
    private static void releaseAll() {
        try {
            for (IsoTree t : linger.keySet()) {
                IsoGridSquare sq = t.getSquare();
                if (sq == null || sq.chunk == null) continue;
                for (int p = 0; p < 4; p++) if (zombie.characters.IsoPlayer.players[p] != null) sq.chunk.getRenderLevels(p).invalidateLevel(0, FBORenderChunk.DIRTY_TREES);
                IsoGridSquare rs = t.getRenderSquare();
                if (rs != null && rs != sq) rs.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_TREES);
            }
        } catch (Throwable e) { /* the set is dropped anyway */ }
        linger.clear();
    }
}

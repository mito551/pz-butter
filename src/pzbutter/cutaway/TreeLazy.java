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
 * it is drawn per frame (isTreeRenderedEveryFrame answers yes) until the next check, which re-bakes its level once. When its level
 * bakes for any other reason before that (Plan 33 E5), the tree stops waiting and goes into that bake.
 */
public final class TreeLazy {
    private TreeLazy() {}

    static volatile boolean on;
    static int lingerMs;
    static long dirtied, skipped;

    static void init() {
        on = Settings.flag("treeRebakeLazy") && Settings.flag("treesInChunkTexture");
        lingerMs = 1500;
        reset();
        WorldExit.join("treeRebakeLazy", TreeLazy::reset).off(() -> on = false).holds(linger::size);
    }

    /** Test seam: the live "would the bake hold this tree now" answer (not translucent, not fading). */
    interface Live {
        boolean translucent(IsoTree t);
    }
    static Live live = t -> FBORenderCell.instance.isTranslucentTree(t);

    /**
     * The trees that wait, each with its expiry and the chunk it stood in when it began to wait. A bake asks only for its own chunk's trees.
     * The chunk is kept because a tree taken out of the world answers no square any more, and its chunk's list must lose it all the same.
     */
    static final class Waiting<T, C> {
        record In<C>(C chunk, long until) {}
        final IdentityHashMap<T, In<C>> all = new IdentityHashMap<>();
        private final IdentityHashMap<C, java.util.ArrayList<T>> byChunk = new IdentityHashMap<>();

        /** chunk: null when the tree has none; it then only expires. */
        void put(T t, C chunk, long until) {
            In<C> was = all.put(t, new In<>(chunk, until));
            if (was != null) {
                if (was.chunk == chunk) return;
                drop(was.chunk, t);
            }
            if (chunk != null) byChunk.computeIfAbsent(chunk, k -> new java.util.ArrayList<>(4)).add(t);
        }

        void remove(T t) {
            In<C> was = all.remove(t);
            if (was != null) drop(was.chunk, t);
        }

        /** Takes the tree off its chunk's list. */
        void drop(C chunk, T t) {
            java.util.ArrayList<T> list = byChunk.get(chunk);
            if (list == null) return;
            list.remove(t);
            if (list.isEmpty()) byChunk.remove(chunk);
        }

        /** Takes out the chunk's trees that match and hands them on; how many there were. */
        int absorb(C chunk, java.util.function.Predicate<T> match, java.util.function.Consumer<T> back) {
            java.util.ArrayList<T> list = byChunk.get(chunk);
            if (list == null) return 0;
            int n = 0;
            for (int i = list.size() - 1; i >= 0; i--) {
                T t = list.get(i);
                if (!match.test(t)) continue;
                list.remove(i);
                all.remove(t);
                back.accept(t);
                n++;
            }
            if (list.isEmpty()) byChunk.remove(chunk);
            return n;
        }

        int chunks() { return byChunk.size(); }
        void clear() { all.clear(); byChunk.clear(); }
    }
    private static final Waiting<IsoTree, IsoChunk> waiting = new Waiting<>();
    private static final IdentityHashMap<IsoTree, Waiting.In<IsoChunk>> linger = waiting.all;
    private static long minExpiryNs = Long.MAX_VALUE;
    private static IsoTree snapTree;
    private static boolean snapBaked, snapBakeableKnown, snapBakeable;
    private static final int CAP = 2048;

    static void reset() { waiting.clear(); minExpiryNs = Long.MAX_VALUE; snapTree = null; snapBakeableKnown = false; dirtied = 0; skipped = 0; }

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
            snapBakeableKnown = false;
        } catch (Throwable e) { fail(e); }
    }

    /** The two stock "changed" writes: the level is dirtied for this tree only when it leaves the bake. */
    public static boolean changed(boolean prev, IsoTree t) {
        try {
            if (!on || snapTree != t) return true;
            boolean bakeable = snapBakeableKnown ? snapBakeable : (snapBakeable = !live.translucent(t));
            snapBakeableKnown = true;
            boolean fading = t.fadeAlpha < 1f;
            return prev || ChunkTrees.dirtyOnFlip(snapBaked, bakeable, fading, snapBaked != (bakeable && !fading));
        } catch (Throwable e) { fail(e); return true; }
    }

    /** The neighbour invalidation: stock's flag, kept only when the tree left the bake; a tree that came back lingers. */
    public static boolean neighbour(boolean flipped, IsoTree t) {
        try {
            if (!on || snapTree != t) return flipped;
            if (!flipped) return false;
            boolean bakeable = snapBakeableKnown ? snapBakeable : !live.translucent(t);
            boolean fading = t.fadeAlpha < 1f;
            boolean wasBaked = snapBaked, nowIn = bakeable && !fading;
            snapTree = null;
            snapBakeableKnown = false;
            if (ChunkTrees.dirtyOnFlip(wasBaked, bakeable, fading, wasBaked != nowIn)) { dirtied++; waiting.remove(t); return true; }
            if (ChunkTrees.lingers(wasBaked, bakeable, fading)) {
                if (linger.size() >= CAP) releaseAll();
                long exp = System.nanoTime() + lingerMs * 1_000_000L;
                IsoGridSquare sq = t.getSquare();
                waiting.put(t, sq == null ? null : sq.chunk, exp);
                if (exp < minExpiryNs) minExpiryNs = exp;
            }
            skipped++;
            return false;
        } catch (Throwable e) { fail(e); return flipped; }
    }

    static long absorbed;

    /** A chunk level starts to bake for player p: its waiting trees go into this bake (it looks at the chunk's own trees only). */
    static void baking(IsoChunk chunk, int level, int p) {
        if (!on || linger.isEmpty()) return;
        try {
            absorbed += waiting.absorb(chunk, t -> {
                IsoGridSquare sq = t.getSquare();
                return sq != null && sq.chunk == chunk && sq.getZ() == level;
            }, t -> {
                IsoGridSquare sq = t.getSquare(), crown = t.getRenderSquare();
                for (int other = 0; other < 4; other++)
                    if (other != p && zombie.characters.IsoPlayer.players[other] != null) chunk.getRenderLevels(other).invalidateLevel(level, FBORenderChunk.DIRTY_TREES);
                if (crown != null && crown != sq && crown.chunk != chunk) crown.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_TREES);
            });
        } catch (Throwable e) { fail(e); }
    }

    /** checkChunksWithTrees, first thing: the trees whose linger has run out go back into the bake (O(1) fast-out when none expired). */
    public static void expire(int p) {
        try {
            if (!on || linger.isEmpty()) return;
            long now = System.nanoTime();
            if (now < minExpiryNs) return;
            long nextMin = Long.MAX_VALUE;
            var it = linger.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                long exp = e.getValue().until();
                if (exp > now) { if (exp < nextMin) nextMin = exp; continue; }
                IsoChunk gone = e.getValue().chunk();
                IsoTree t = e.getKey();
                it.remove();   // the entry is void after this
                waiting.drop(gone, t);
                IsoGridSquare sq = t.getSquare();
                if (sq == null || sq.chunk == null) continue;
                if (p >= 0) sq.chunk.getRenderLevels(p).invalidateLevel(0, FBORenderChunk.DIRTY_TREES);
                IsoGridSquare rs = t.getRenderSquare();
                if (rs != null && rs != sq) rs.invalidateRenderChunkLevel(FBORenderChunk.DIRTY_TREES);
            }
            minExpiryNs = nextMin;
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
        waiting.clear();
        minExpiryNs = Long.MAX_VALUE;
    }
}

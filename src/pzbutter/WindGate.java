package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.function.Predicate;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoObject;
import zombie.iso.objects.ObjectRenderEffects;

/**
 * Plan 32 windGate. With the wind sprite option on, an object that has a wind effect is drawn every frame and never baked into its chunk
 * texture, even while the wind is calm and every sway offset is exactly 0. The effects are shared entries of two static pools in
 * ObjectRenderEffects (WIND_EFFECTS, WIND_EFFECTS_TREES, 3 x 15 each). Once per game tick, after the pools update, this checks whether every
 * entry of a pool is at rest (all eight offsets 0). A pool turns calm after FRAMES ticks in a row at rest; at the first tick that is not at rest
 * it turns windy again at once (a calm pool must never hold a swaying object in the bake). While a pool is calm, the call sites in
 * FBORenderCell.isObjectRenderLayer_MinusFloor / _Translucent and FBORenderObjectHighlight.isRenderedEveryFrame get null for its entries, so
 * the object bakes; a baked object drawn with zero offsets looks the same. On each flip the render levels of the loaded chunks are
 * invalidated once. Trees never reach the wind call (the predicates return "every frame" for IsoTree first), so they are unaffected.
 * Dynamic effects (a player brushing a bush, the random rustle) are not pool entries and pass through unchanged.
 */
@On(Threads.Kind.ANY)
public final class WindGate {
    private WindGate() {}

    /** ObjectRenderEffects.updateStatic runs once per game tick and moves the sway pools; the gate looks at them right after. */
    @Patch(className = "zombie.iso.objects.ObjectRenderEffects", methodName = "updateStatic")
    @Uses({"windGate"})
    public static class Observe {
        @Patch.OnExit
        public static void exit() { tick(); }
    }

    /** Off (five failures, the stale-flip limit or a failed invalidation): chunks baked while a pool was calm are invalidated once more, so no plant stays frozen. */
    static final Guard guard = new Guard("windGate", WindGate::tripped);

    /** Bit 1: the FBORenderCell rewrite applied; bit 2: the FBORenderObjectHighlight rewrite applied. The gate works only with both (half of them would let the highlight code treat a baked bush as per frame). */
    static volatile int applied;
    static final int BOTH = 3;

    static void applied(int bit) { applied |= bit; }

    private static void tripped() {
        try { if (calm[0] || calm[1]) invalidate.run(); }
        catch (Throwable ignored) { }
    }
    /** Ticks in a row at rest before a pool turns calm. */
    static final int FRAMES = 180;
    /** Flips caused by a query that found a calm pool's entry swaying (the tick check missed it) before the gate disarms. */
    static final int STALE_LIMIT = 400;
    /** IsoChunk.invalidateRenderChunkLevels flag: FBORenderLevels.DIRTY_OBJECT_MODIFY (the render layer of an object changed). */
    static final long DIRTY = 256L;

    /** Entry -> pool index (0 = WIND_EFFECTS, 1 = WIND_EFFECTS_TREES). Identity: effects have no equals. */
    static final IdentityHashMap<Object, Integer> POOL_OF = new IdentityHashMap<>();
    static final boolean[] calm = new boolean[2];
    static final int[] agree = new int[2];
    static int flips, staleFlips;
    static long gated;
    static boolean resolved;
    private static long windowStartNs;
    private static int windowFlips;

    /** Test seams: whether one effect is at rest, and what a flip invalidates. */
    static volatile Predicate<Object> rest = WindGate::effectAtRest;
    static volatile Runnable invalidate = WindGate::invalidateLoadedChunks;

    static void init() {
        try { guard.arm(); }
        catch (Throwable t) { guard.on = false; }
        reset();
    }

    /** Test and bench seam: the two pools' entries (replaces the game's arrays; marks the pools resolved). */
    static void registerPools(java.util.List<?> pool0, java.util.List<?> pool1) {
        POOL_OF.clear();
        for (Object o : pool0) POOL_OF.put(o, 0);
        for (Object o : pool1) POOL_OF.put(o, 1);
        resolved = true;
    }

    static boolean isCalm(int pool) { return calm[pool]; }
    static int flipCount() { return flips; }
    static int staleCount() { return staleFlips; }
    static boolean poolsRegistered() { return resolved; }
    /** Test seam: the pool is calm now (as if FRAMES ticks at rest had passed). */
    static void forceCalm(int pool) { calm[pool] = true; agree[pool] = 0; }

    static void reset() {
        POOL_OF.clear();
        calm[0] = calm[1] = false;
        agree[0] = agree[1] = 0;
        flips = 0; staleFlips = 0; gated = 0;
        windowStartNs = 0; windowFlips = 0;
        resolved = false;
    }

    /** All eight offsets exactly 0 (-0.0 counts). */
    static boolean atRest(double x1, double y1, double x2, double y2, double x3, double y3, double x4, double y4) {
        return x1 == 0 && y1 == 0 && x2 == 0 && y2 == 0 && x3 == 0 && y3 == 0 && x4 == 0 && y4 == 0;
    }

    static boolean effectAtRest(Object o) {
        ObjectRenderEffects e = (ObjectRenderEffects) o;
        return atRest(e.x1, e.y1, e.x2, e.y2, e.x3, e.y3, e.x4, e.y4);
    }

    /** One tick of one pool: windy at once when not at rest, calm after FRAMES ticks at rest. Returns true when the state flipped. */
    static boolean step(int pool, boolean poolAtRest) {
        if (calm[pool]) {
            if (poolAtRest) return false;
            calm[pool] = false;
            agree[pool] = 0;
            return true;
        }
        if (!poolAtRest) { agree[pool] = 0; return false; }
        if (++agree[pool] < FRAMES) return false;
        calm[pool] = true;
        agree[pool] = 0;
        return true;
    }

    /** A call site's effect: null when it belongs to a calm pool and is at rest, else unchanged. */
    static Object gate(Object r) {
        if (r == null) return null;
        Integer p = POOL_OF.get(r);
        if (p == null || !calm[p]) return r;
        if (rest.test(r)) { gated++; return null; }
        // the tick check missed a swaying entry: windy at once
        calm[p] = false;
        agree[p] = 0;
        note(p, true);
        invalidate.run();
        return r;
    }

    private static void note(int pool, boolean stale) {
        if (stale && ++staleFlips >= STALE_LIMIT) {
            guard.on = false;
            Log.say("windGate off: " + staleFlips + " flips found a calm pool swaying");
            tripped();
        }
        long now = System.nanoTime();
        if (windowStartNs == 0) windowStartNs = now;
        windowFlips++;
        if (now - windowStartNs >= 60_000_000_000L) {
            Log.say("windGate: " + windowFlips + " flips in " + (now - windowStartNs) / 1_000_000_000L + " s");
            windowStartNs = now;
            windowFlips = 0;
        }
        if (++flips <= 20) Log.say("windGate: pool " + pool + (calm[pool] ? " calm (baked)" : " windy (per frame)") + ", flip " + flips);
    }

    public static ObjectRenderEffects wind(IsoObject o) {
        ObjectRenderEffects r = o.getWindRenderEffects();
        if (!guard.on || applied != BOTH) return r;
        try { return (ObjectRenderEffects) gate(r); }
        catch (Throwable t) { guard.fail(t); return r; }
    }

    public static ObjectRenderEffects apply(IsoObject o) {
        ObjectRenderEffects r = o.getObjectRenderEffectsToApply();
        if (!guard.on || applied != BOTH) return r;
        try { return (ObjectRenderEffects) gate(r); }
        catch (Throwable t) { guard.fail(t); return r; }
    }

    private static VarHandle windH, treesH;

    /** Fills POOL_OF once every entry of both pools exists (ObjectRenderEffects.init fills them); false until then. */
    static boolean resolvePools() {
        if (resolved) return true;
        if (windH == null) {
            windH = Game.staticField(ObjectRenderEffects.class, "WIND_EFFECTS", ObjectRenderEffects[][].class);
            treesH = Game.staticField(ObjectRenderEffects.class, "WIND_EFFECTS_TREES", ObjectRenderEffects[][].class);
            if (windH == null || treesH == null) { guard.on = false; return false; }
        }
        ObjectRenderEffects[][] a = (ObjectRenderEffects[][]) windH.get(), b = (ObjectRenderEffects[][]) treesH.get();
        IdentityHashMap<Object, Integer> m = new IdentityHashMap<>();
        if (!collect(a, 0, m) || !collect(b, 1, m)) return false;
        POOL_OF.putAll(m);
        resolved = true;
        return true;
    }

    private static boolean collect(Object[][] pool, int idx, IdentityHashMap<Object, Integer> into) {
        if (pool == null) return false;
        for (Object[] row : pool) {
            if (row == null) return false;
            for (Object e : row) {
                if (e == null) return false;
                into.put(e, idx);
            }
        }
        return true;
    }

    /** The holder's entry: observes only when both call-site rewrites applied. */
    public static void tick() {
        try { if (applied == BOTH) observe(); }
        catch (Throwable t) { guard.fail(t); }
    }

    /** ObjectRenderEffects.updateStatic exit (game thread, once per tick): the pools were just updated. */
    public static void observe() {
        if (!guard.on) return;
        try {
            if (!resolvePools()) return;
            boolean[] allRest = {true, true};
            for (var en : POOL_OF.entrySet()) {
                int p = en.getValue();
                if (allRest[p] && !rest.test(en.getKey())) allRest[p] = false;
            }
            boolean flipped = false;
            for (int p = 0; p < 2; p++) if (step(p, allRest[p])) { note(p, false); flipped = true; }
            if (flipped) {
                try { invalidate.run(); }
                catch (Throwable t) {
                    guard.on = false;
                    Log.say("windGate off: the chunk invalidation failed: " + t);
                }
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    static void invalidateLoadedChunks() {
        var cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.currentCell;
        if (cell == null) return;
        var seen = java.util.Collections.newSetFromMap(new IdentityHashMap<zombie.iso.IsoChunk, Boolean>());
        int w = zombie.iso.IsoChunkMap.chunkGridWidth;
        for (int p = 0; p < zombie.characters.IsoPlayer.numPlayers; p++) {
            var map = cell.getChunkMap(p);
            if (map == null) continue;
            for (int x = 0; x < w; x++) for (int y = 0; y < w; y++) {
                var c = map.getChunk(x, y);
                if (c != null && seen.add(c)) c.invalidateRenderChunkLevels(DIRTY);
            }
        }
    }
}

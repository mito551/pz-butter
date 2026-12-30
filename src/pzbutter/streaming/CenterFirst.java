package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * D3 centerFirstLoad (single player): at a world load the streamer's requests are ordered nearest the spawn chunk first (the comparator has no
 * player yet), the loader stops waiting for the whole queue once the 7 x 7 chunks around the spawn are loaded, only the chunks within
 * centerFirstEntryRadius of it are handed over before the first frame (the rest go back to the queue for the per-frame hand-over), and the
 * lighting engine is fed nearest-first for 20 s.
 * <p>centerFirstJoin does the same when joining a server, around the spawn the server sent. The loading screen asks a second time whether the
 * streamer is idle: {@link #screenBusy}. A near chunk the server never answers holds the screen exactly as long as it does in the game.
 */
public final class CenterFirst {
    private CenterFirst() {}

    static volatile boolean on, join;
    static int entryRadius = 3;
    static final int RADIUS = 3;
    static final long LIGHT_NS = 20_000_000_000L;

    static void init() {
        on = Settings.flag("centerFirstLoad");
        join = Settings.flag("centerFirstJoin");
        entryRadius = 3;
        reset();
        WorldExit.join("centerFirstLoad", CenterFirst::reset).off(() -> on = false).holds(deferred::size).beforeToo();
    }

    static volatile boolean haveCenter, enteredEarly, entryDone;
    static volatile int cx, cy;
    static volatile long earlyAt;
    private static final List<Object> deferred = new ArrayList<>();

    /** Test seams: the game's network classes and the world do not initialise headless. */
    static java.util.function.BooleanSupplier mp = () -> IntroSkip.mp.getAsBoolean();
    static BiPredicate<Integer, Integer> valid = (x, y) -> zombie.iso.IsoWorld.instance.getMetaGrid().isValidChunk(x, y);
    static Supplier<Object> poll = () -> zombie.iso.IsoChunk.loadGridSquare.poll();
    static Consumer<Object> add = c -> zombie.iso.IsoChunk.loadGridSquare.add((zombie.iso.IsoChunk) c);
    static ToLongFunction<Object> coords = c -> key(((zombie.iso.IsoChunk) c).wx, ((zombie.iso.IsoChunk) c).wy);
    static Supplier<List<Object>> loadedNow = () -> { var l = new ArrayList<zombie.iso.IsoChunk>(); zombie.iso.IsoChunk.loadGridSquare.copyTo(l); return new ArrayList<Object>(l); };

    static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }

    // ---- pure ----

    /** A chunk at (dx, dy) from the centre is handed over before the first frame. */
    static boolean entryKeep(int dx, int dy, int r) { return Math.abs(dx) <= r && Math.abs(dy) <= r; }

    /** Every valid chunk within r of (cx, cy) is loaded (a centre that is not valid never passes). */
    static boolean nearLoaded(int cx, int cy, int r, BiPredicate<Integer, Integer> valid, BiPredicate<Integer, Integer> loaded) {
        if (!valid.test(cx, cy)) return false;
        for (int dy = -r; dy <= r; dy++)
            for (int dx = -r; dx <= r; dx++)
                if (valid.test(cx + dx, cy + dy) && !loaded.test(cx + dx, cy + dy)) return false;
        return true;
    }

    /** The cells of a w x w grid, nearest the (cx, cy) cell first; equal distances keep the stock row order. */
    static int[] order(int w, int cx, int cy) {
        Integer[] idx = new Integer[w * w];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, java.util.Comparator.comparingLong(i -> { long dx = i % w - cx, dy = i / w - cy; return dx * dx + dy * dy; }));   // stable
        int[] out = new int[idx.length];
        for (int i = 0; i < out.length; i++) out[i] = idx[i];
        return out;
    }

    private record Order(int w, int cx, int cy, int[] cells) {}
    private static volatile Order cached;

    // ---- hooks (public: called from the rewritten game classes) ----

    /** IsoWorld.init, before WorldStreamer.create: the load centre is the spawn chunk. */
    public static void centerSet() {
        try {
            reset();
            if (!on || !join && mp.getAsBoolean()) return;
            cx = Math.floorDiv(zombie.iso.IsoChunkMap.worldXa, 8);
            cy = Math.floorDiv(zombie.iso.IsoChunkMap.worldYa, 8);
            haveCenter = true;
        } catch (Throwable t) {
            on = false;
        }
    }

    /** WorldStreamer.ChunkComparator.init, last step: with no player yet, the first position is the centre of the load centre chunk. */
    public static void comparatorFill(zombie.iso.Vector2[] pos) {
        try {
            if (!haveCenter || !on) return;
            for (var p : pos) if (p.x != -1.0f || p.y != -1.0f) return;
            pos[0].x = cx * 8 + 4;
            pos[0].y = cy * 8 + 4;
        } catch (Throwable t) { /* stock order */ }
    }

    /**
     * IsoWorld.init's streamer wait: the stock answer, or "not busy" once the chunks around the centre are in (the rest keeps streaming).
     * On a server the streamer looks idle for a moment in about every third join while hundreds of chunks are still on their way; init then
     * went on, and the near ones came 9 s later (34 s against 25 s from the menu to the world, C-572). There "idle" counts only once the near
     * chunks are in, or when it lasts {@link #IDLE_NS}.
     */
    public static boolean loadBusy(zombie.iso.WorldStreamer ws) {
        boolean busy = ws.isBusy();
        try {
            if (!on || !haveCenter || enteredEarly || !busy && !mp.getAsBoolean()) return busy;
            Set<Long> got = new HashSet<>();
            for (Object c : loadedNow.get()) got.add(coords.applyAsLong(c));
            if (nearLoaded(cx, cy, RADIUS, valid, (x, y) -> got.contains(key(x, y)))) {
                enteredEarly = true;
                earlyAt = System.nanoTime();
                Log.say("centerFirstLoad: entering with " + got.size() + " chunks loaded");
                return false;
            }
            if (busy) { idleSince = 0; return true; }
            if (!valid.test(cx, cy)) return false;
            long now = System.nanoTime();
            if (idleSince == 0) { idleSince = now | 1; queues(ws, got.size()); }
            return now - idleSince < IDLE_NS;
        } catch (Throwable t) {
            on = false;
        }
        return busy;
    }

    static final long IDLE_NS = 2_000_000_000L;
    static volatile long idleSince;

    private static void queues(zombie.iso.WorldStreamer ws, int in) {
        var s = new StringBuilder("centerFirstJoin: idle with ").append(in).append(" chunks in;");   // @dev
        for (var f : zombie.iso.WorldStreamer.class.getDeclaredFields()) try { f.setAccessible(true); Object v = f.get(ws); if (v instanceof java.util.Collection<?> c) s.append(' ').append(f.getName()).append('=').append(c.size()); else if (f.getName().equals("chunkHeadMain")) s.append(" head=").append(v != null); } catch (Throwable t) { }   // @dev
        Log.say(s.toString());   // @dev
    }

    /**
     * The loading screen's own wait, after IsoWorld.init: the far chunks do not hold it once the near ones are in. It asks for them itself: in
     * about every third join the game's first wait saw an idle streamer and ended at once, and then this one is the only one (C-572).
     * Nothing leaves the queue between the two waits (IngameState.enter empties it), so both can ask the same way. Single player keeps the
     * game's own answer: there it gained nothing (11.7 and 12.6 s against 12.3 and 11.3 s from the menu to the world, 2026-12-30).
     */
    public static boolean screenBusy(zombie.iso.WorldStreamer ws) {
        if (!on || !mp.getAsBoolean()) return ws.isBusy();
        return !enteredEarly && loadBusy(ws);
    }

    /**
     * IsoChunkMap.processAllLoadGridSquare's polls: the stock queue poll, until an early entry; then chunks outside the entry radius wait in a
     * side list and go back into the queue when it is empty (the per-frame hand-over takes them).
     */
    public static Object pollLoad() {
        if (!enteredEarly || entryDone || !on) return poll.get();
        try {
            for (;;) {
                Object c = poll.get();
                if (c == null) {
                    entryDone = true;
                    for (Object d : deferred) add.accept(d);
                    deferred.clear();
                    return null;
                }
                long k = coords.applyAsLong(c);
                if (entryKeep((int) (k >> 32) - cx, (int) k - cy, entryRadius)) return c;
                deferred.add(c);
            }
        } catch (Throwable t) {
            on = false;
            entryDone = true;
            for (Object d : deferred) add.accept(d);
            deferred.clear();
            return poll.get();
        }
    }

    /** LightingJNI.update's grid walk: iteration k visits the k-th nearest cell to the centre for 20 s after an early entry. */
    public static zombie.iso.IsoChunk lightChunk(zombie.iso.IsoChunkMap map, int x, int y) {
        try {
            if (enteredEarly && on && System.nanoTime() - earlyAt < LIGHT_NS) {
                int w = zombie.iso.IsoChunkMap.chunkGridWidth, ccx = cx - map.getWorldXMin(), ccy = cy - map.getWorldYMin();
                Order o = cached;
                if (o == null || o.w != w || o.cx != ccx || o.cy != ccy) cached = o = new Order(w, ccx, ccy, order(w, ccx, ccy));
                int k = y * w + x;
                if (k >= 0 && k < o.cells.length) return map.getChunk(o.cells[k] % w, o.cells[k] / w);
            }
        } catch (Throwable t) { /* stock walk */ }
        return map.getChunk(x, y);
    }

    /** World exit (and the start of each load): forget the centre and anything deferred. */
    static void reset() {
        haveCenter = false; enteredEarly = false; entryDone = false; earlyAt = 0; idleSince = 0; cached = null;
        synchronized (deferred) { deferred.clear(); }
    }
}

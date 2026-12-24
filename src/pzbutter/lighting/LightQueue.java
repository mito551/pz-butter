package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * F1 lightingBudget / lightingFlush / lightInfoChunkGate and F2 lightingNewChunkBudget. LightingJNI.getChunkDirty reads and clears its flag,
 * so one queue is its only reader: when the lighting counter changes it reads every on-screen chunk level once into an ordered queue; the
 * game's own per-chunk loop then asks LightHooks.dirty and is answered from the queue, the oldest budget chunks first.
 */
final class LightQueue {
    private LightQueue() {}

    static int budget, newBudget, backlog = 8;
    static boolean flushOn, gateOn;

    static void init() {
        budget = Settings.num("lightingBudget");
        flushOn = Settings.flag("lightingFlush");
        gateOn = Settings.flag("lightInfoChunkGate");
        newBudget = Settings.num("lightingNewChunkBudget");
        backlog = 8;
        reset();
        WorldExit.join("lightingBudget", LightQueue::reset).off(() -> { budget = newBudget = 0; flushOn = gateOn = false; }).holds(() -> { int n = 0; for (DirtyQueue d : queues) n += d.size(); return n; }).beforeToo();
    }

    static boolean active() { return budget > 0 || gateOn; }

    static final class Entry {
        final Object chunk;
        long mask;
        Entry(Object c, long m) { chunk = c; mask = m; }
    }

    /** Chunk levels waiting for a refresh, oldest first. Bit i of a mask is level i - 32. */
    static final class DirtyQueue {
        final LinkedHashMap<Long, Entry> q = new LinkedHashMap<>();

        void put(long key, Object chunk, long mask) {
            if (mask == 0) return;
            Entry e = q.get(key);
            if (e == null) q.put(key, new Entry(chunk, mask)); else e.mask |= mask;
        }

        boolean isEmpty() { return q.isEmpty(); }
        int size() { return q.size(); }
        void clear() { q.clear(); }

        /**
         * Takes the oldest chunks that still have an on-screen level (budget of them, 0 = all). Levels that are off screen stay queued (their mark was read
         * from the engine and cannot be read again): a chunk with none on screen is skipped without counting, one with some is split.
         */
        LinkedHashMap<Long, Entry> select(int budget, java.util.function.BiFunction<Object, Long, Long> onScreenMask) {
            LinkedHashMap<Long, Entry> out = new LinkedHashMap<>();
            ArrayList<Long> drop = new ArrayList<>();
            for (var e : q.entrySet()) {
                if (budget > 0 && out.size() >= budget) break;
                Entry en = e.getValue();
                long m = onScreenMask.apply(en.chunk, en.mask);
                if (m == 0) continue;
                long rest = en.mask & ~m;
                if (rest == 0) { drop.add(e.getKey()); out.put(e.getKey(), en); }
                else { en.mask = rest; out.put(e.getKey(), new Entry(en.chunk, m)); }
            }
            for (Long k : drop) q.remove(k);
            return out;
        }
    }

    /** One read of every chunk's dirty mask: the only place the engine's flag is asked. */
    static void collect(DirtyQueue q, List<?> chunks, java.util.function.ToLongFunction<Object> maskOf, java.util.function.ToLongFunction<Object> keyOf) {
        for (Object c : chunks) q.put(keyOf.applyAsLong(c), c, maskOf.applyAsLong(c));
    }

    /** Takes one level out of a selected entry: true when it was marked. */
    static boolean take(HashMap<Long, Entry> sel, long key, int level) {
        Entry e = sel.get(key);
        if (e == null) return false;
        long bit = 1L << (level + 32 & 63);
        if ((e.mask & bit) == 0) return false;
        e.mask &= ~bit;
        if (e.mask == 0) sel.remove(key);
        return true;
    }

    /** True when a square's light must be refreshed this frame: its level is marked, or it has no light info yet. */
    static boolean refreshSquare(boolean gate, boolean levelMarked, boolean hasInfo) {
        return !gate || levelMarked || !hasInfo;
    }

    static long key(int wx, int wy) { return (long) wx << 32 | wy & 0xFFFFFFFFL; }

    // ---- F2: never-lit chunk budget (pure) ----

    /** Chunk picks (indices into the grid by distance from the centre, nearest first) for one pass; ties by index. */
    static int[] nearest(int[] xs, int[] ys, int cx, int cy, int count) {
        Integer[] ix = new Integer[xs.length];
        for (int i = 0; i < ix.length; i++) ix[i] = i;
        java.util.Arrays.sort(ix, (a, b) -> {
            int da = (xs[a] - cx) * (xs[a] - cx) + (ys[a] - cy) * (ys[a] - cy), db = (xs[b] - cx) * (xs[b] - cx) + (ys[b] - cy) * (ys[b] - cy);
            return da != db ? Integer.compare(da, db) : Integer.compare(a, b);
        });
        int n = Math.min(count, ix.length);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = ix[i];
        return out;
    }

    /** Backlog state per player: off while more than backlog chunks are never lit, until a pass finds none. */
    static boolean backlogOff(boolean wasOff, int pending, int backlog) {
        if (wasOff) return pending != 0;
        return pending > backlog;
    }

    /** True when a chunk the lighting pass would light goes through: lit chunks always, never-lit ones only inside the nearest set or with the budget off. */
    static boolean litThisPass(boolean neverLit, boolean inNearest, boolean budgetOff) {
        return !neverLit || budgetOff || inNearest;
    }

    // ---- live state (game thread) ----

    static final int PLAYERS = 4;
    static final DirtyQueue[] queues = new DirtyQueue[PLAYERS];
    @SuppressWarnings("unchecked")
    static final HashMap<Long, Entry>[] selected = new HashMap[PLAYERS];
    static final int[] seen = new int[PLAYERS];
    static final boolean[] off = new boolean[PLAYERS];
    static final java.util.Set<Object>[] nearestSet = newSets();
    static final boolean[] passOff = new boolean[PLAYERS];

    @SuppressWarnings("unchecked")
    private static java.util.Set<Object>[] newSets() { return new java.util.Set[PLAYERS]; }

    static {
        for (int i = 0; i < PLAYERS; i++) { queues[i] = new DirtyQueue(); selected[i] = new HashMap<>(); nearestSet[i] = new java.util.HashSet<>(); }
    }

    static void reset() {
        for (int i = 0; i < PLAYERS; i++) { queues[i].clear(); selected[i].clear(); seen[i] = 0; off[i] = false; nearestSet[i].clear(); passOff[i] = true; }
    }

    // ---- real game access ----

    interface Reader {
        int counter(int p);
        boolean chunkDirty(int p, int wx, int wy, int level);
    }

    static Reader jni = new Reader() {
        public int counter(int p) { return zombie.iso.LightingJNI.getUpdateCounter(p); }
        public boolean chunkDirty(int p, int wx, int wy, int level) { return zombie.iso.LightingJNI.getChunkDirty(p, wx, wy, level); }
    };

    private static MethodHandle levelRefresh;

    /** FBORenderCell.updateChunkLevelLighting (private), for the flush. */
    static boolean refreshLevel(int p, zombie.iso.IsoChunk c, int level) throws Throwable {
        if (levelRefresh == null) {
            var lk = Game.lookup(zombie.iso.fboRenderChunk.FBORenderCell.class);
            levelRefresh = lk.findVirtual(zombie.iso.fboRenderChunk.FBORenderCell.class, "updateChunkLevelLighting",
                MethodType.methodType(boolean.class, int.class, zombie.iso.IsoChunk.class, int.class));
        }
        return (boolean) levelRefresh.invoke(zombie.iso.fboRenderChunk.FBORenderCell.instance, p, c, level);
    }
}

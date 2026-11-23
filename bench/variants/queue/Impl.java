import java.util.*;
import java.util.function.BiFunction;
/**
 * The queue of chunk levels whose light changed. Each frame some chunks are taken out oldest first and asked, level by level, whether a level was marked.
 * put runs once per on-screen chunk per lighting change (about 300 a time), select once per frame, take once per level of the selected chunks (a few hundred a frame). Game thread only.
 * Level numbers run -32..31; bit (level + 32) of a mask stands for a level.
 */
final class Impl {
    /** A chunk and its marked levels. The test reads chunk and mask; keep both fields (public, same names and types). */
    static final class Entry {
        final Object chunk; long mask;
        Entry(Object c, long m) { chunk = c; mask = m; }
    }

    /** Chunks waiting, by key (a long), oldest first by the time of their first put. Add the fields you need. */
    static final class DirtyQueue {
        /** Marks levels of a chunk: a new key goes to the end of the queue, a known key keeps its place and its mask gets the new bits (or). mask 0 does nothing. */
        void put(long key, Object chunk, long mask) { throw new UnsupportedOperationException(); }
        boolean isEmpty() { throw new UnsupportedOperationException(); }
        int size() { throw new UnsupportedOperationException(); }
        void clear() { throw new UnsupportedOperationException(); }
        /**
         * Takes chunks out of the queue, oldest first, until budget of them were kept (budget 0 or less = all of them). For each taken chunk onScreenMask(chunk, mask) gives the
         * part of its mask still wanted; 0 drops the chunk (it is out of the queue, not in the result and does not count against the budget). Kept chunks go into the returned
         * map in the order taken, with their mask replaced by the wanted part (same Entry objects as in the queue). The chunks left over stay queued in their order.
         */
        LinkedHashMap<Long, Entry> select(int budget, BiFunction<Object, Long, Long> onScreenMask) { throw new UnsupportedOperationException(); }
    }

    /**
     * Asks a selected chunk for one level: true when the bit (level + 32) of its mask is set, and then clears it; the entry leaves sel when its mask becomes 0.
     * false when the key or the bit is not there.
     */
    static boolean take(Map<Long, Entry> sel, long key, int level) { throw new UnsupportedOperationException(); }
}

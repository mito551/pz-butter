package zvffix;

import java.util.Arrays;
import java.util.function.LongPredicate;

/**
 * Variant A of the Tiles cache map: open addressing over parallel long[]/int[] arrays with
 * linear probing, power-of-two capacity, tombstones for removal, rehash-all growth at
 * 2/3 filled. Keys are never 0 (the tile key carries a 2^52 offset), so 0 marks an empty
 * slot and Long.MIN_VALUE a tombstone.
 */
public final class LongIntMap implements CacheMap {
    private static final long EMPTY = 0L;
    private static final long DELETED = Long.MIN_VALUE;
    private static final int MIN_CAP = 16;

    private long[] keys;
    private int[] vals;
    private int mask;
    private int live;
    private int filled;   // live + tombstones

    public LongIntMap() {
        keys = new long[MIN_CAP];
        vals = new int[MIN_CAP];
        mask = MIN_CAP - 1;
    }

    private static int start(long key) {
        return (int) ((key * 0x9E3779B97F4A7C15L) >>> 40);
    }

    @Override
    public void put(long key, int value) {
        int firstDeleted = -1;
        int i = start(key) & mask;
        for (long k; (k = keys[i]) != EMPTY; i = (i + 1) & mask) {
            if (k == key) {
                vals[i] = value;
                return;
            }
            if (k == DELETED && firstDeleted < 0) firstDeleted = i;
        }
        // keys[i] is EMPTY: the end of this probe chain
        if (firstDeleted >= 0) {
            keys[firstDeleted] = key;   // tombstone becomes live: filled unchanged
            vals[firstDeleted] = value;
        } else {
            keys[i] = key;
            vals[i] = value;
            filled++;
        }
        live++;

        if (filled * 3 > keys.length * 2) grow();
    }

    private void grow() {
        long[] ok = keys;
        int[] ov = vals;
        int n = keys.length << 1;
        keys = new long[n];
        vals = new int[n];
        mask = n - 1;
        int remaining = live;
        live = 0;
        filled = 0;
        for (int i = 0; i < ok.length && remaining > 0; i++) {
            long k = ok[i];
            if (k != EMPTY && k != DELETED) {
                put(k, ov[i]);
                remaining--;
            }
        }
    }

    private int find(long key) {
        int i = start(key) & mask;
        for (long k; (k = keys[i]) != EMPTY; i = (i + 1) & mask) {
            if (k == key) return i;
        }
        return -1;
    }

    @Override
    public int get(long key) {
        int i = find(key);
        return i >= 0 ? vals[i] : Integer.MIN_VALUE;
    }

    @Override
    public boolean containsKey(long key) {
        return find(key) >= 0;
    }

    @Override
    public boolean remove(long key) {
        int i = find(key);
        if (i < 0) return false;
        keys[i] = DELETED;
        live--;
        return true;
    }

    @Override
    public int size() {
        return live;
    }

    @Override
    public void clear() {
        Arrays.fill(keys, EMPTY);
        live = 0;
        filled = 0;
    }

    @Override
    public int removeNotMatching(LongPredicate keep) {
        int before = live;
        for (int i = 0; i < keys.length; i++) {
            long k = keys[i];
            if (k != EMPTY && k != DELETED && !keep.test(k)) {
                keys[i] = DELETED;
                live--;
            }
        }
        return before - live;
    }
}

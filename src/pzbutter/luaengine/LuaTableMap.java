package pzbutter;

import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * The store of one Lua table in little memory: keys and values side by side in one array, in the order they came, and, from nine entries on, an
 * index of small numbers into it. It answers like the game's LinkedHashMap: the same order (a changed value keeps its place, a key that was
 * removed and comes back goes to the end), null values allowed, null keys too.
 *
 * <p>Not synchronized, as the map it replaces. A reader on another thread during a change can miss an entry, but never fails.
 */
public final class LuaTableMap extends AbstractMap<Object, Object> {
    private static final Object GONE = new Object(), NULL = new Object();
    private static final int SCAN = 8;   // up to here the keys are looked through one by one

    private Object[] kv;     // key 0, value 0, key 1, value 1 ...; a removed key is GONE
    private int[] index;     // hash place -> entry number + 1 in the low 20 bits, bits of the hash above them, 0 = free; twice the places at least; null while few
    private long tags;       // while few: a byte of each key's hash, entry 0 lowest, so that most other keys need not be looked at
    private int end, live;   // entries used in kv, and how many of them are there
    private int changes;

    private static int spread(Object k) { int h = k.hashCode() * 0x9E3779B9; return h ^ h >>> 16; }   // whole numbers have hash codes that end in zeros

    private static final long LOW = 0x0101010101010101L, HIGH = 0x8080808080808080L;
    private static final int ENTRY = (1 << 20) - 1;

    private int find(Object k) {
        Object[] a = kv;
        if (a == null) return -1;
        int h = spread(k);
        int[] ix = index;
        if (ix == null) {
            long x = tags ^ (h >>> 24) * LOW;
            for (long m = x - LOW & ~x & HIGH; m != 0; m &= m - 1) {   // bytes that are equal (and now and then one above such a byte)
                int i = Long.numberOfTrailingZeros(m) >>> 3 << 1;
                if (i >= a.length || i >= end * 2) return -1;
                Object o = a[i];
                if (o == k || k.equals(o)) return i;
            }
            return -1;
        }
        int mask = ix.length - 1, tag = h & ~ENTRY;
        for (int p = h & mask, e; (e = ix[p]) != 0; p = p + 1 & mask) {
            if ((e & ~ENTRY) != tag) continue;
            int i = ((e & ENTRY) - 1) * 2;
            if (i >= a.length) continue;   // another thread is changing the table
            Object o = a[i];
            if (o == k || k.equals(o)) return i;
        }
        return -1;
    }

    @Override public Object get(Object k) {
        int i = find(k == null ? NULL : k);
        Object[] a = kv;
        return i < 0 || a == null || i >= a.length ? null : a[i + 1];
    }

    @Override public boolean containsKey(Object k) { return find(k == null ? NULL : k) >= 0; }
    @Override public int size() { return live; }
    @Override public boolean isEmpty() { return live == 0; }

    @Override public Object put(Object key, Object value) {
        Object k = key == null ? NULL : key;
        int i = find(k);
        if (i >= 0) { Object old = kv[i + 1]; kv[i + 1] = value; return old; }
        if (kv == null) kv = new Object[4];
        else if (end * 2 == kv.length) room();
        int e = end;
        kv[e * 2 + 1] = value;
        kv[e * 2] = k;
        end = e + 1;
        live++;
        changes++;
        if (index != null) enter(index, k, e);
        else if (end > SCAN) reindex();
        else tag(e, k);
        return null;
    }

    /** Full: closes the gaps when a quarter of the places are gaps, else grows. */
    private void room() {
        if (end - live > end >> 2) {
            Object[] a = new Object[kv.length];
            int n = 0;
            for (int i = 0; i < end * 2; i += 2) if (kv[i] != GONE) { a[n] = kv[i]; a[n + 1] = kv[i + 1]; n += 2; }
            kv = a;
            end = n / 2;
            if (end > SCAN) reindex();
            else { index = null; for (int e = 0; e < end; e++) tag(e, kv[e * 2]); }
        } else {
            int n = end * 2 <= 64 ? end * 2 : end + (end >> 1);
            if (n >= ENTRY) throw new IllegalStateException("a Lua table of " + end + " entries");
            kv = Arrays.copyOf(kv, n * 2);
            if (n > SCAN && (index == null || index.length < n * 2)) reindex();
        }
    }

    private void reindex() {
        int[] ix = new int[Integer.highestOneBit(Math.max(kv.length / 2, 8) * 2 - 1) * 2];
        for (int e = 0; e < end; e++) if (kv[e * 2] != GONE) enter(ix, kv[e * 2], e);
        index = ix;
    }

    private static void enter(int[] ix, Object k, int e) {
        int mask = ix.length - 1, h = spread(k), p = h & mask;
        while (ix[p] != 0) p = p + 1 & mask;
        ix[p] = h & ~ENTRY | e + 1;
    }

    private void tag(int e, Object k) { tags = tags & ~(0xFFL << e * 8) | (long) (spread(k) >>> 24) << e * 8; }

    @Override public Object remove(Object key) {
        int i = find(key == null ? NULL : key);
        if (i < 0) return null;
        Object old = kv[i + 1];
        drop(i);
        return old;
    }

    /** Leaves a gap; the index keeps pointing at it, so searches go on past it. The last entry, and an emptied table, give their place back. */
    private void drop(int i) {
        kv[i] = GONE;
        kv[i + 1] = null;
        live--;
        changes++;
        if (live == 0) { end = 0; if (index != null) Arrays.fill(index, 0); Arrays.fill(kv, null); }
        else if (index == null && i == end * 2 - 2) { kv[i] = null; end--; }
    }

    @Override public void clear() {
        if (live != 0) changes++;
        kv = null;
        index = null;
        end = live = 0;
    }

    private abstract class Iter<T> implements Iterator<T> {
        int next = skip(0), last = -1, seen = changes;

        private int skip(int i) { while (i < end * 2 && kv[i] == GONE) i += 2; return i; }
        @Override public boolean hasNext() { return next < end * 2; }

        int step() {
            if (seen != changes) throw new ConcurrentModificationException();
            if (next >= end * 2) throw new NoSuchElementException();
            last = next;
            next = skip(next + 2);
            return last;
        }

        @Override public void remove() {
            if (last < 0) throw new IllegalStateException();
            if (seen != changes) throw new ConcurrentModificationException();
            drop(last);
            last = -1;
            seen = changes;
        }
    }

    private static Object key(Object k) { return k == NULL ? null : k; }

    /** The keys in order, in one new array: what a Lua "pairs" starts with. */
    private Object[] keys() {
        Object[] out = new Object[live];
        int n = 0;
        for (int i = 0; i < end * 2 && n < out.length; i += 2) if (kv[i] != GONE) out[n++] = key(kv[i]);
        return out;
    }

    @Override public Set<Object> keySet() {
        return new AbstractSet<>() {
            @Override public int size() { return live; }
            @Override public boolean contains(Object o) { return containsKey(o); }
            @Override public boolean remove(Object o) { boolean had = containsKey(o); LuaTableMap.this.remove(o); return had; }
            @Override public void clear() { LuaTableMap.this.clear(); }
            @Override public Object[] toArray() { return keys(); }
            @Override public Iterator<Object> iterator() { return new Iter<>() { @Override public Object next() { return key(kv[step()]); } }; }
        };
    }

    @Override public Collection<Object> values() {
        return new AbstractCollection<>() {
            @Override public int size() { return live; }
            @Override public void clear() { LuaTableMap.this.clear(); }
            @Override public Iterator<Object> iterator() { return new Iter<>() { @Override public Object next() { return kv[step() + 1]; } }; }
        };
    }

    @Override public Set<Map.Entry<Object, Object>> entrySet() {
        return new AbstractSet<>() {
            @Override public int size() { return live; }
            @Override public void clear() { LuaTableMap.this.clear(); }
            @Override public Iterator<Map.Entry<Object, Object>> iterator() {
                return new Iter<>() {
                    @Override public Map.Entry<Object, Object> next() {
                        int i = step();
                        return new AbstractMap.SimpleEntry<>(key(kv[i]), kv[i + 1]) {
                            @Override public Object setValue(Object v) { put(getKey(), v); return super.setValue(v); }
                        };
                    }
                };
            }
        };
    }
}

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

final class Impl {
    /** == ; else equals for Double, Float, Integer, Long, Boolean and String of the same class; else false. */
    static boolean same(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        Class<?> c = a.getClass();
        if (c != b.getClass()) return false;
        return (c == Double.class || c == String.class || c == Boolean.class || c == Integer.class || c == Float.class
            || c == Long.class) && a.equals(b);
    }

    static final class ReadSet {
        static final int INDEX_AT = 4;

        /** One table's keys seen so far. */
        static final class Slot {
            Object[] keys = new Object[INDEX_AT];
            int n;
            int[] idx;   // key position + 1, 0 = empty; open addressing, linear probe, load <= 1/2
            boolean on;

            private static boolean plain(Object k) {
                return k instanceof String || k instanceof Double || k instanceof Boolean || k instanceof Integer
                    || k instanceof Long || k instanceof Float;
            }

            private static int hash(Object k) { int h = k.hashCode() * 0x9E3779B9; return h ^ (h >>> 15); }

            boolean has(Object key, boolean useIndex) {
                if (on && useIndex && plain(key)) {
                    int m = idx.length - 1;
                    for (int i = hash(key) & m, p; (p = idx[i]) != 0; i = (i + 1) & m) if (same(keys[p - 1], key)) return true;
                    return false;
                }
                for (int i = 0; i < n; i++) if (same(keys[i], key)) return true;
                return false;
            }

            void put(Object key, int indexAt) {
                if (n == keys.length) keys = Arrays.copyOf(keys, n * 2);
                keys[n++] = key;
                if (on) { if (plain(key)) insert(n - 1); }
                else if (n >= indexAt) build();
            }

            private void build() {
                int cap = 16;
                while (cap < n * 2 + 2) cap <<= 1;
                if (idx == null || idx.length < cap) idx = new int[cap];
                else Arrays.fill(idx, 0, idx.length, 0);
                on = true;
                for (int i = 0; i < n; i++) if (plain(keys[i])) insert(i);
            }

            private void insert(int pos) {
                if ((n + 1) * 2 > idx.length) { build(); return; }   // grows, and re-inserts every plain key
                int m = idx.length - 1, i = hash(keys[pos]) & m;
                while (idx[i] != 0) i = (i + 1) & m;
                idx[i] = pos + 1;
            }

            void clear() {
                Arrays.fill(keys, 0, n, null);
                n = 0;
                on = false;
            }
        }

        private Object[] tables = new Object[16], keys = new Object[16], values = new Object[16];
        private int n;
        private final boolean dedupe;
        private final int indexAt;
        private final IdentityHashMap<Object, Slot> slots = new IdentityHashMap<>();
        private final ArrayList<Slot> free = new ArrayList<>();
        private Object lastTable;
        private Slot last;

        /** dedupe: keep each (table, key) once. indexAt: keys in a slot before it builds its index (MAX_VALUE: never). */
        ReadSet(boolean dedupe, int indexAt) {
            this.dedupe = dedupe;
            this.indexAt = indexAt;
        }

        void add(Object table, Object key, Object value) {
            if (dedupe) {
                Slot s = table == lastTable && last != null ? last : slotFor(table);
                if (s.has(key, indexAt != Integer.MAX_VALUE)) return;
                s.put(key, indexAt);
            }
            if (n == tables.length) {
                tables = Arrays.copyOf(tables, n * 2);
                keys = Arrays.copyOf(keys, n * 2);
                values = Arrays.copyOf(values, n * 2);
            }
            tables[n] = table;
            keys[n] = key;
            values[n++] = value;
        }

        private Slot slotFor(Object table) {
            Slot s = slots.get(table);
            if (s == null) {
                s = free.isEmpty() ? new Slot() : free.remove(free.size() - 1);
                slots.put(table, s);
            }
            lastTable = table;
            return last = s;
        }

        int size() { return n; }

        Object tableAt(int i) { return tables[i]; }

        Object keyAt(int i) { return keys[i]; }

        Object valueAt(int i) { return values[i]; }

        /** True when the table's slot has built its index. */
        boolean indexed(Object table) { Slot s = slots.get(table); return s != null && s.on; }

        void clear() {
            Arrays.fill(tables, 0, n, null);
            Arrays.fill(keys, 0, n, null);
            Arrays.fill(values, 0, n, null);
            n = 0;
            for (Slot s : slots.values()) { s.clear(); free.add(s); }
            slots.clear();
            lastTable = null;
            last = null;
        }
    }
}

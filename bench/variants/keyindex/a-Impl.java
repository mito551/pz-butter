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

    /**
     * The read record of one UI window render: every (table, key, value) the Lua render read from a Lua table, in read order.
     * With dedupe, a (table, key) pair is kept ONCE (its first value; a later read of the same key is dropped); two keys are the
     * same when same(a, b) says so. Each table has its own key list. Once a table has indexAt keys, repeat tests for that table
     * go through an open-addressing hash index over its String/Double/Integer/Long/Float/Boolean keys (keys of any other class
     * are always found by a linear scan of that table's keys). Below indexAt keys the scan is linear. The kept entries, their order
     * and their values must be identical to a plain linear dedupe. Without dedupe every read is kept.
     * Hot path: add() runs once per Lua table read (thousands per UI frame); clear() runs once per render and must make the
     * object reusable without reallocating its big arrays. Tables are compared by identity.
     */
    static final class ReadSet {
        static final int INDEX_AT = 4;
        private static final Object NO_TABLE = new Object();

        private final boolean dedupe;
        private final int indexAt;
        // every kept entry, in order
        private Object[] tables = new Object[16], keys = new Object[16], values = new Object[16];
        private int size;
        // per-table state, looked up by identity through a small open-addressing table
        private Object[] idTab = new Object[16];
        private int[] idState = new int[16];
        private int idCount;
        private State[] states = new State[8];
        private int nStates;

        ReadSet(boolean dedupe, int indexAt) {
            this.dedupe = dedupe;
            this.indexAt = indexAt;
        }

        void add(Object table, Object key, Object value) {
            if (dedupe) {
                State st = stateFor(table);
                if (st.contains(key)) return;
                append(table, key, value);
                st.addKey(key, indexAt);
                return;
            }
            append(table, key, value);
        }

        int size() { return size; }
        Object tableAt(int i) { return tables[i]; }
        Object keyAt(int i) { return keys[i]; }
        Object valueAt(int i) { return values[i]; }

        boolean indexed(Object table) {
            if (!dedupe) return false;
            int i = findState(table);
            return i >= 0 && states[i].indexed;
        }

        void clear() {
            size = 0;
            Arrays.fill(idTab, null);
            idCount = 0;
            for (int i = 0; i < nStates; i++) states[i].reset();
            nStates = 0;
        }

        private void append(Object table, Object key, Object value) {
            if (size == tables.length) {
                int n = size * 2;
                tables = Arrays.copyOf(tables, n);
                keys = Arrays.copyOf(keys, n);
                values = Arrays.copyOf(values, n);
            }
            tables[size] = table;
            keys[size] = key;
            values[size] = value;
            size++;
        }

        private int findState(Object table) {
            Object tk = table != null ? table : NO_TABLE;
            int mask = idTab.length - 1;
            int s = System.identityHashCode(tk) & mask, step = 0;
            while (idTab[s] != null) {
                if (idTab[s] == tk) return idState[s];
                step++;
                s = (s + step) & mask;
            }
            return -1;
        }

        private State stateFor(Object table) {
            int i = findState(table);
            if (i >= 0) return states[i];
            if (nStates == states.length) states = Arrays.copyOf(states, nStates * 2);
            State st = states[nStates];
            if (st == null) states[nStates] = st = new State();
            st.table = table;
            Object tk = table != null ? table : NO_TABLE;
            placeId(tk, nStates);
            nStates++;
            idCount++;
            if (idCount * 2 > idTab.length) rehashId();
            return st;
        }

        private void placeId(Object tk, int stateIdx) {
            int mask = idTab.length - 1;
            int s = System.identityHashCode(tk) & mask, step = 0;
            while (idTab[s] != null) {
                step++;
                s = (s + step) & mask;
            }
            idTab[s] = tk;
            idState[s] = stateIdx;
        }

        private void rehashId() {
            Object[] oldTab = idTab;
            int[] oldState = idState;
            idTab = new Object[oldTab.length * 2];
            idState = new int[oldTab.length * 2];
            for (int i = 0; i < oldTab.length; i++) {
                if (oldTab[i] == null) continue;
                int mask = idTab.length - 1;
                int s = System.identityHashCode(oldTab[i]) & mask, step = 0;
                while (idTab[s] != null) {
                    step++;
                    s = (s + step) & mask;
                }
                idTab[s] = oldTab[i];
                idState[s] = oldState[i];
            }
        }

        /** Keys of one table in order, plus its hash index once it has reached indexAt keys. */
        private static final class State {
            Object table;
            Object[] keys = new Object[8];
            int n;
            boolean indexed;
            // index slots hold the key objects themselves; null = empty. Kept all-null while not indexed.
            Object[] slots;
            int icount;

            void reset() {
                table = null;
                n = 0;
                if (indexed) {
                    Arrays.fill(slots, null);
                    indexed = false;
                }
                icount = 0;
            }

            boolean contains(Object k) {
                if (indexed && indexable(k)) return containsIndexed(k);
                for (int j = 0; j < n; j++) if (same(keys[j], k)) return true;
                return false;
            }

            void addKey(Object k, int indexAt) {
                if (n == keys.length) keys = Arrays.copyOf(keys, n * 2);
                keys[n++] = k;
                if (indexed) {
                    if (indexable(k)) insert(k);
                } else if (n >= indexAt) {
                    build();
                }
            }

            private void build() {
                if (slots == null) slots = new Object[8];
                for (int j = 0; j < n; j++) if (indexable(keys[j])) insert(keys[j]);
                indexed = true;
            }

            private boolean containsIndexed(Object k) {
                int mask = slots.length - 1;
                int s = mix(k.hashCode()) & mask, step = 0;
                while (true) {
                    Object e = slots[s];
                    if (e == null) return false;
                    if (same(e, k)) return true;
                    step++;
                    s = (s + step) & mask;
                }
            }

            private void insert(Object k) {
                if ((icount + 1) * 2 > slots.length) grow();
                place(slots, k);
                icount++;
            }

            private void grow() {
                Object[] old = slots;
                slots = new Object[old.length * 2];
                for (Object e : old) if (e != null) place(slots, e);
            }

            private static void place(Object[] arr, Object k) {
                int mask = arr.length - 1;
                int s = mix(k.hashCode()) & mask, step = 0;
                while (arr[s] != null) {
                    step++;
                    s = (s + step) & mask;
                }
                arr[s] = k;
            }

            /** Only String/Double/Integer/Long/Float/Boolean can be found through the index. */
            private static boolean indexable(Object k) {
                if (k == null) return false;
                Class<?> c = k.getClass();
                return c == String.class || c == Double.class || c == Integer.class || c == Long.class
                    || c == Float.class || c == Boolean.class;
            }

            /** murmur3 fmix32 finalizer. */
            private static int mix(int h) {
                h ^= h >>> 16;
                h *= 0x85ebca6b;
                h ^= h >>> 13;
                h *= 0xc2b2ae35;
                h ^= h >>> 16;
                return h;
            }
        }
    }
}

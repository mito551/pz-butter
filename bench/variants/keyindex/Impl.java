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
        ReadSet(boolean dedupe, int indexAt) { throw new UnsupportedOperationException(); }
        void add(Object table, Object key, Object value) { throw new UnsupportedOperationException(); }
        int size() { throw new UnsupportedOperationException(); }
        Object tableAt(int i) { throw new UnsupportedOperationException(); }
        Object keyAt(int i) { throw new UnsupportedOperationException(); }
        Object valueAt(int i) { throw new UnsupportedOperationException(); }
        /** True when that table's key list is currently answered through a hash index (it has reached indexAt keys). */
        boolean indexed(Object table) { throw new UnsupportedOperationException(); }
        void clear() { throw new UnsupportedOperationException(); }
    }
}

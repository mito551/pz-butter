import java.util.*;
public class Test {
    /** The oracle: plain linear dedupe per table. */
    static final class Oracle {
        final List<Object[]> out = new ArrayList<>();
        void add(Object t, Object k, Object v) {
            for (Object[] e : out) if (e[0] == t && Impl.same(e[1], k)) return;
            out.add(new Object[] {t, k, v});
        }
    }
    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }
    public static void main(String[] a) {
        Random rnd = new Random(31);
        Object[] tables = {new Object(), new Object(), new Object()};
        Object[] pool = new Object[60];
        for (int i = 0; i < pool.length; i++)
            pool[i] = switch (i % 6) { case 0 -> "k" + i; case 1 -> (double) i; case 2 -> i % 2 == 0; case 3 -> (Object) Integer.valueOf(i); case 4 -> new Object(); default -> "k" + (i - 5); };
        for (int round = 0; round < 50; round++) {
            Impl.ReadSet rs = new Impl.ReadSet(true, Impl.ReadSet.INDEX_AT);
            Oracle o = new Oracle();
            for (int i = 0; i < 400; i++) {
                Object t = tables[rnd.nextInt(tables.length)], k = pool[rnd.nextInt(pool.length)], v = rnd.nextInt(5);
                rs.add(t, k, v);
                o.add(t, k, v);
            }
            check(rs.size() == o.out.size(), "size round " + round);
            for (int i = 0; i < rs.size(); i++)
                check(rs.tableAt(i) == o.out.get(i)[0] && rs.keyAt(i) == o.out.get(i)[1] && rs.valueAt(i).equals(o.out.get(i)[2]), "entry " + i);
            rs.clear();
            check(rs.size() == 0 && !rs.indexed(tables[0]), "clear");
        }
        Object t = new Object();
        Impl.ReadSet rs = new Impl.ReadSet(true, Impl.ReadSet.INDEX_AT);
        for (int i = 0; i < 10; i++) rs.add(t, "f" + i, i);
        rs.add(t, new String("f3"), 99);
        check(rs.size() == 10 && rs.valueAt(3).equals(3), "equal keys, first value stays");
        Impl.ReadSet off = new Impl.ReadSet(false, Impl.ReadSet.INDEX_AT);
        off.add(t, "a", 1); off.add(t, "a", 1);
        check(off.size() == 2, "no dedupe keeps all");
        // index at 4
        rs = new Impl.ReadSet(true, Impl.ReadSet.INDEX_AT);
        for (int i = 0; i < 3; i++) rs.add(t, "k" + i, i);
        check(!rs.indexed(t), "not at 3");
        rs.add(t, "k3", 3);
        check(rs.indexed(t), "indexed at 4");
        for (int i = 4; i < 300; i++) rs.add(t, "k" + i, i);
        for (int i = 0; i < 300; i++) rs.add(t, "k" + i, -1);
        check(rs.size() == 300 && rs.valueAt(150).equals(150), "grown index");
        rs.clear();
        rs.add(t, "z", 1);
        check(!rs.indexed(t) && rs.size() == 1, "reused slot starts linear");
        // non-plain keys: identity, linear
        Object x = new Object(), y = new Object();
        rs = new Impl.ReadSet(true, Impl.ReadSet.INDEX_AT);
        for (int i = 0; i < 6; i++) rs.add(t, "k" + i, i);
        rs.add(t, x, 1); rs.add(t, x, 2); rs.add(t, y, 3);
        check(rs.size() == 8, "identity keys once");
        // a never-index set (the oracle path used by tests)
        rs = new Impl.ReadSet(true, Integer.MAX_VALUE);
        for (int i = 0; i < 50; i++) rs.add(t, "k" + i, i);
        for (int i = 0; i < 50; i++) rs.add(t, "k" + i, i);
        check(rs.size() == 50 && !rs.indexed(t), "never index");
        System.out.println("PASS");
    }
}

package pzbutter;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** luaCompactTables: after any run of changes the compact store answers and lists exactly like a LinkedHashMap. */
public final class LuaTableMapTest {
    private LuaTableMapTest() {}

    record Clash(int id) { @Override public int hashCode() { return id & 3; } }

    static Object key(Random r, int range) {
        int n = r.nextInt(range);
        return switch (r.nextInt(5)) { case 0 -> (double) n; case 1 -> new String("k" + n); case 2 -> ("k" + n).intern(); case 3 -> new Clash(n); default -> r.nextInt(40) == 0 ? null : (Object) (double) -n; };
    }

    private static void same(Map<Object, Object> a, Map<Object, Object> b, String when) {
        assert a.size() == b.size() && a.isEmpty() == b.isEmpty() : when + ": size " + a.size() + " / " + b.size();
        assert java.util.Arrays.equals(a.keySet().toArray(), b.keySet().toArray()) : when + ": keys " + a.keySet() + " / " + b.keySet();
        assert new ArrayList<>(a.values()).equals(new ArrayList<>(b.values())) : when + ": values";
        assert new ArrayList<>(a.entrySet()).equals(new ArrayList<>(b.entrySet())) && a.equals(b) && b.equals(a) && a.hashCode() == b.hashCode() : when + ": entries";
    }

    public static void run() {
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            int range = 1 << 1 + r.nextInt(8), adds = 2 + r.nextInt(6);
            Map<Object, Object> ours = new LuaTableMap(), theirs = new LinkedHashMap<>();
            for (int n = 0; n < 600; n++) {
                Object k = key(r, range);
                int what = r.nextInt(10);
                String when = "seed " + seed + " step " + n;
                if (what < adds) { Object v = r.nextInt(30) == 0 ? null : (Object) n; assert java.util.Objects.equals(ours.put(k, v), theirs.put(k, v)) : when; }
                else if (what < 9) assert java.util.Objects.equals(ours.remove(k), theirs.remove(k)) : when;
                else if (r.nextInt(60) == 0) { ours.clear(); theirs.clear(); }
                else if (r.nextInt(8) == 0) {
                    boolean odd = r.nextBoolean();
                    for (Map<Object, Object> m : List.of(ours, theirs)) { int i = 0; for (Iterator<?> it = m.entrySet().iterator(); it.hasNext(); ) { it.next(); if ((i++ & 1) == 0 == odd) it.remove(); } }
                }
                Object q = key(r, range);
                assert java.util.Objects.equals(ours.get(q), theirs.get(q)) && ours.containsKey(q) == theirs.containsKey(q) : when;
                if (n % 20 == 0) same(ours, theirs, when);
            }
            same(ours, theirs, "seed " + seed + " end");
        }
        Map<Object, Object> m = new LuaTableMap();
        m.put(1.0, "a");
        m.put(2.0, "b");
        Iterator<Object> it = m.keySet().iterator();
        it.next();
        m.put(3.0, "c");
        boolean thrown = false;
        try { it.next(); } catch (java.util.ConcurrentModificationException e) { thrown = true; }
        assert thrown : "a change during a walk is noticed";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = CompactTables.rewrite(FastTest.bytes(CompactTables.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

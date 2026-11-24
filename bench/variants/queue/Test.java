import java.util.*;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    static Impl.DirtyQueue q(long... keys) { var d = new Impl.DirtyQueue(); for (long k : keys) d.put(k, "c" + k, 1L << 32); return d; }
    public static void main(String[] args) {
        var d = q(5, 3, 9, 1);
        var sel = d.select(2, (c, m) -> m);
        check(new ArrayList<>(sel.keySet()).equals(List.of(5L, 3L)), "oldest first " + sel.keySet());
        check(d.size() == 2 && !d.isEmpty(), "rest stay");
        check(new ArrayList<>(d.select(2, (c, m) -> m).keySet()).equals(List.of(9L, 1L)), "next batch");
        check(d.isEmpty(), "empty");
        d.put(7, "c7", 2); d.put(8, "c8", 1); d.put(7, "c7", 4);
        var s2 = d.select(0, (c, m) -> m);
        check(new ArrayList<>(s2.keySet()).equals(List.of(7L, 8L)) && s2.get(7L).mask == 6 && s2.get(7L).chunk.equals("c7"), "merge keeps place");
        d.put(1, "x", 0); check(d.isEmpty(), "mask 0 is nothing");
        d = q(1, 2, 3, 4);
        var s3 = d.select(2, (c, m) -> c.equals("c2") ? 0L : m);
        check(new ArrayList<>(s3.keySet()).equals(List.of(1L, 3L)) && d.size() == 1, "dropped does not count " + s3.keySet());
        d = q(1, 2); check(d.select(0, (c, m) -> 0L).isEmpty() && d.isEmpty(), "all dropped");
        d = q(1, 2); d.select(1, (c, m) -> m); d.clear(); check(d.isEmpty() && d.size() == 0, "clear");
        d = new Impl.DirtyQueue(); d.put(4, "c", 0b1000); var s4 = d.select(1, (c, m) -> m & 0b0100L); check(s4.isEmpty() && d.isEmpty(), "masked to zero dropped");
        var m = new HashMap<Long, Impl.Entry>(); m.put(1L, new Impl.Entry("c", (1L << 32) | (1L << 33)));
        check(!Impl.take(m, 1L, 5) && !Impl.take(m, 2L, 0), "take misses");
        check(Impl.take(m, 1L, 0) && m.containsKey(1L) && !Impl.take(m, 1L, 0), "take once");
        check(Impl.take(m, 1L, 1) && m.isEmpty(), "last bit removes");
        m.put(2L, new Impl.Entry("c", 1L << 0)); check(Impl.take(m, 2L, -32) && m.isEmpty(), "level -32 is bit 0");
        m.put(3L, new Impl.Entry("c", 1L << 63)); check(Impl.take(m, 3L, 31), "level 31 is bit 63");
        Random r = new Random(4);
        for (int t = 0; t < 2000; t++) {
            var dq = new Impl.DirtyQueue(); var ref = new LinkedHashMap<Long, Long>(); var chunks = new HashMap<Long, Object>();
            int ops = 1 + r.nextInt(60);
            for (int i = 0; i < ops; i++) { long k = r.nextInt(25); long mk = r.nextInt(8) == 0 ? 0 : 1L << r.nextInt(64); Object c = chunks.computeIfAbsent(k, x -> "c" + x); dq.put(k, c, mk); if (mk != 0) ref.merge(k, mk, (x, y) -> x | y); }
            check(dq.size() == ref.size(), "size");
            int budget = r.nextInt(8); long dropBit = 1L << r.nextInt(64);
            var got = dq.select(budget, (c, mk) -> mk & ~dropBit);
            var it = ref.entrySet().iterator(); var want = new LinkedHashMap<Long, Long>();
            while (it.hasNext() && (budget <= 0 || want.size() < budget)) { var e = it.next(); it.remove(); long mk = e.getValue() & ~dropBit; if (mk != 0) want.put(e.getKey(), mk); }
            check(new ArrayList<>(got.keySet()).equals(new ArrayList<>(want.keySet())), "keys " + t);
            for (var e : got.entrySet()) check(e.getValue().mask == want.get(e.getKey()) && e.getValue().chunk.equals("c" + e.getKey()), "mask " + t);
            check(dq.size() == ref.size(), "left over");
            var rest = dq.select(0, (c, mk) -> mk); check(new ArrayList<>(rest.keySet()).equals(new ArrayList<>(ref.keySet())), "left over order");
        }
        System.out.println("OK");
    }
}

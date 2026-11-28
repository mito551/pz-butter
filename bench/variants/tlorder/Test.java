import java.util.*;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    static final class Sq { int x, y; Sq(int x, int y) { this.x = x; this.y = y; } }
    static long xy(Object o) { Sq s = (Sq) o; return (long) s.x << 32 | s.y & 0xFFFFFFFFL; }
    public static void main(String[] args) {
        Sq a = new Sq(1, 1), b = new Sq(2, 1), c = new Sq(3, 5), d = new Sq(0, 2);
        List<Sq> la = new ArrayList<>(List.of(a, b)), lb = new ArrayList<>(List.of(c)), lc = new ArrayList<>(List.of(d)), out = List.of(d, a, b, c);
        Impl.Entry e = Impl.capture(la, lb, lc, out, Test::xy);
        check(Impl.same(e, la, lb, lc, Test::xy), "same");
        check(!Impl.same(e, List.of(b, a), lb, lc, Test::xy), "order");
        check(!Impl.same(e, List.of(a), List.of(b, c), lc, Test::xy), "other lists");
        check(!Impl.same(e, la, lb, List.of(), Test::xy), "fewer");
        check(!Impl.same(e, la, List.of(new Sq(3, 5)), lc, Test::xy), "another object");
        check(!Impl.same(null, List.of(), List.of(), List.of(), Test::xy), "null entry");
        ArrayList<Object> into = new ArrayList<>(); into.add("x"); Impl.copyOut(e, into);
        check(into.equals(List.of("x", d, a, b, c)), "copyOut appends in order");
        la.clear(); lb.add(a); lc.set(0, a);
        check(!Impl.same(e, la, lb, lc, Test::xy) && Impl.same(e, List.of(a, b), List.of(c), List.of(d), Test::xy), "the entry does not follow the lists");
        out = null;
        a.x = 9;
        check(!Impl.same(e, List.of(a, b), List.of(c), List.of(d), Test::xy), "moved square");
        a.x = 1;
        check(Impl.same(e, List.of(a, b), List.of(c), List.of(d), Test::xy), "moved back");
        Impl.Entry empty = Impl.capture(List.of(), List.of(), List.of(), List.of(), Test::xy);
        check(Impl.same(empty, List.of(), List.of(), List.of(), Test::xy) && !Impl.same(empty, List.of(a), List.of(), List.of(), Test::xy), "empty");
        Random r = new Random(3);
        for (int t = 0; t < 3000; t++) {
            List<Sq> pool = new ArrayList<>(); for (int i = 0; i < 40; i++) pool.add(new Sq(r.nextInt(30), r.nextInt(30)));
            Collections.shuffle(pool, r);
            List<Sq> x = pool.subList(0, r.nextInt(15)), y = pool.subList(15, 15 + r.nextInt(12)), z = pool.subList(27, 27 + r.nextInt(13));
            List<Sq> res = new ArrayList<>(pool.subList(0, r.nextInt(40))); Collections.shuffle(res, r);
            Impl.Entry en = Impl.capture(x, y, z, res, Test::xy);
            check(Impl.same(en, x, y, z, Test::xy), "same random");
            ArrayList<Object> o = new ArrayList<>(); Impl.copyOut(en, o); check(o.equals(res), "out random");
            if (!x.isEmpty()) { List<Sq> x2 = new ArrayList<>(x); Collections.swap(x2, 0, x2.size() - 1); if (x2.size() > 1) check(!Impl.same(en, x2, y, z, Test::xy), "swap detected"); }
        }
        System.out.println("OK");
    }
}

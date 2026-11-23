import java.util.*;
public class Bench {
    static int sink;
    static final class Sq { int x, y; Sq(int x, int y) { this.x = x; this.y = y; } }
    static long xy(Object o) { Sq s = (Sq) o; return (long) s.x << 32 | s.y & 0xFFFFFFFFL; }
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(2);
        for (int sc = 0; sc < 3; sc++) {
            int na = sc == 0 ? 3 : sc == 1 ? 25 : 150, nb = sc == 0 ? 1 : sc == 1 ? 5 : 20, nc = sc == 0 ? 2 : sc == 1 ? 20 : 100;
            List<Sq> la = sq(r, na), lb = sq(r, nb), lc = sq(r, nc);
            List<Sq> out = new ArrayList<>(); out.addAll(lc); out.addAll(lb); out.addAll(la);
            Impl.Entry e = Impl.capture(la, lb, lc, out, Bench::xy);
            int n = 200000 / (1 + sc * sc * 3);
            for (int w = 0; w < 5; w++) { hit(e, la, lb, lc, n); cap(la, lb, lc, out, n / 4); }
            long[] t = new long[7];
            for (int k = 0; k < 7; k++) t[k] = hit(e, la, lb, lc, n);
            System.out.println("scenario=same_and_copy_" + (na + nb + nc) + "_squares ns_per_call=" + (median(t) / (double) n));
            for (int k = 0; k < 7; k++) t[k] = cap(la, lb, lc, out, n / 4);
            System.out.println("scenario=capture_" + (na + nb + nc) + "_squares ns_per_call=" + (median(t) / (double) (n / 4)));
        }
    }
    static List<Sq> sq(Random r, int n) { List<Sq> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(new Sq(r.nextInt(8), r.nextInt(8))); return l; }
    static long hit(Impl.Entry e, List<Sq> a, List<Sq> b, List<Sq> c, int n) { ArrayList<Object> into = new ArrayList<>(); long t = System.nanoTime(); int s = 0;
        for (int i = 0; i < n; i++) { into.clear(); if (Impl.same(e, a, b, c, Bench::xy)) { Impl.copyOut(e, into); s += into.size(); } } sink += s; return System.nanoTime() - t; }
    static long cap(List<Sq> a, List<Sq> b, List<Sq> c, List<Sq> out, int n) { long t = System.nanoTime(); int s = 0; for (int i = 0; i < n; i++) s += Impl.capture(a, b, c, out, Bench::xy).hashCode() & 1; sink += s; return System.nanoTime() - t; }
}

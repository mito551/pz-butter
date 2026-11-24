import java.util.*;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        check(Impl.keepRect(350, 275, 100, 50, 800, 600, 1f, 0.5f), "centre kept");
        check(!Impl.keepRect(2800, 275, 100, 50, 800, 600, 1f, 0.5f), "far right dropped");
        check(Impl.keepRect(2800, 275, 100, 50, 800, 600, 1f, 0.1f), "kept at a tenth");
        check(!Impl.keepRect(0, 0, 10, 10, 800, 600, 0f, 0.5f) && !Impl.keepRect(0, 0, 10, 10, 800, 600, 1f, 0f), "no zoom, no keep");
        Random r = new Random(5);
        int skipped = 0;
        for (int i = 0; i < 400000; i++) {
            float rx = r.nextInt(6000) - 2500, ry = r.nextInt(4000) - 1500, rw = 20 + r.nextInt(900), rh = 20 + r.nextInt(500), sw = 800 + r.nextInt(3000), sh = 600 + r.nextInt(1500);
            float zc = 0.25f + r.nextInt(8) * 0.25f, zw = 0.1f + r.nextInt(8) * 0.1f;
            double s = (double) zw / zc, cx = (rx + rw / 2.0 - sw / 2.0) * s + sw / 2.0, cy = (ry + rh / 2.0 - sh / 2.0) * s + sh / 2.0;
            double hw = rw * s / 2, hh = rh * s / 2, mw = rw * s, mh = rh * s;
            double[] m = {cx + hw + mw, sw - (cx - hw - mw), cy + hh + mh, sh - (cy - hh - mh)};
            double min = Math.min(Math.min(Math.abs(m[0]), Math.abs(m[1])), Math.min(Math.abs(m[2]), Math.abs(m[3])));
            if (min < 0.01) { skipped++; continue; }
            boolean want = m[0] > 0 && m[1] > 0 && m[2] > 0 && m[3] > 0;
            check(Impl.keepRect(rx, ry, rw, rh, sw, sh, zc, zw) == want, "keepRect random " + i);
        }
        check(skipped < 4000, "few skipped " + skipped);
        check(Impl.planBudget(0, 0f, 10, 12) == 6 && Impl.planBudget(12, 11f, 10, 12) == 6 && Impl.planBudget(6, 11f, 10, 12) == 4 && Impl.planBudget(4, 11f, 10, 12) == 4, "budget");
        check(Impl.planBudget(12, 5f, 10, 12) == 12 && Impl.planBudget(8, 9f, 10, 12) == 8 && Impl.planBudget(4, 5f, 10, 2) == 4 && Impl.planBudget(10, 7.5f, 10, 12) == 10 && Impl.planBudget(10, 7.4f, 10, 12) == 12, "budget limits");
        for (int f = 0; f < 3000; f++) { int last = r.nextInt(30); float ms = r.nextFloat() * 20; int fm = 1 + r.nextInt(15), mx = r.nextInt(20);
            int n = last < 4 ? 4 : last; if (ms > fm) n /= 2; else if (ms < fm * 0.75f) n += 2; n = Math.max(4, Math.min(Math.max(4, mx), n));
            check(Impl.planBudget(last, ms, fm, mx) == n, "budget random"); }
        check(Arrays.equals(Impl.planNearest(new double[] {9, 1, 4, 1, 16}, 3), new int[] {1, 3, 2}), "nearest ties");
        check(Impl.planNearest(new double[] {2}, 5).length == 1 && Impl.planNearest(new double[0], 3).length == 0 && Impl.planNearest(new double[] {1, 2}, 0).length == 0, "short");
        for (int t = 0; t < 2000; t++) {
            int len = r.nextInt(500); double[] d = new double[len]; for (int i = 0; i < len; i++) d[i] = r.nextInt(40);
            double[] copy = d.clone(); int n = r.nextInt(30);
            Integer[] ix = new Integer[len]; for (int i = 0; i < len; i++) ix[i] = i;
            Arrays.sort(ix, (x, y) -> d[x] != d[y] ? Double.compare(d[x], d[y]) : Integer.compare(x, y));
            int[] got = Impl.planNearest(d, n);
            check(got.length == Math.min(n, len), "len");
            for (int i = 0; i < got.length; i++) check(got[i] == ix[i], "nearest random " + t);
            check(Arrays.equals(d, copy), "dist not modified");
        }
        System.out.println("OK");
    }
}

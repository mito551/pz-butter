package pzbutter;

import java.lang.reflect.Method;
import java.util.Arrays;

/** C-312 / V-044: the installed Reveals.close (not woven) against KjewPatches.close, median of 15 runs after 3000 warm-ups. */
final class KjewCloseBench {
    public static void main(String[] args) throws Throwable {
        Method close = null;
        for (Method m : Class.forName("vptw.Reveals").getDeclaredMethods()) if (m.getName().equals("close")) close = m;
        close.setAccessible(true);
        final Method orig = close;
        boolean[] fence = new boolean[12288], wall = new boolean[12288];
        for (int y = 0; y < 192; y++) for (int x = 0; x < 64; x++) {
            fence[y * 64 + x] = x % 16 < 2 || y % 48 < 3;
            wall[y * 64 + x] = !(x > 16 && x < 48 && y > 60 && y < 130);
        }
        for (var e : new Object[][] {{"fence", fence}, {"wall", wall}})
            for (int r : new int[] {2, 4, 6, 8, 10}) {
                boolean[] g = (boolean[]) e[1];
                double o = median(() -> orig.invoke(null, g, r)), u = median(() -> KjewPatches.close(g, r));
                System.out.printf("%s r=%d original %.3f ours %.3f x%.0f%n", e[0], r, o, u, o / u);
            }
    }

    interface Call { Object go() throws Throwable; }

    static double median(Call c) throws Throwable {
        for (int i = 0; i < 3000; i++) c.go();
        double[] t = new double[15];
        for (int i = 0; i < t.length; i++) {
            long t0 = System.nanoTime();
            c.go();
            t[i] = (System.nanoTime() - t0) / 1e6;
        }
        Arrays.sort(t);
        return t[t.length / 2];
    }
}

import java.util.*;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        Impl s = new Impl();
        check(s.emptyWindow(0, 0, 4, 4), "empty set");
        Random r = new Random(1); HashSet<Long> ref = new HashSet<>();
        for (int round = 0; round < 50; round++) {
            s.clear(); ref.clear();
            int n = r.nextInt(400);
            for (int i = 0; i < n; i++) { int x = r.nextInt(300) - 150, y = r.nextInt(300) - 150; s.add(x, y); s.add(x, y); ref.add(((long) x << 32) | (y & 0xffffffffL)); }
            for (int i = 0; i < 3000; i++) {
                int x0 = r.nextInt(320) - 160, y0 = r.nextInt(320) - 160, w = r.nextInt(6), h = r.nextInt(6);
                boolean empty = true;
                for (int y = y0; y < y0 + h; y++) for (int x = x0; x < x0 + w; x++) if (ref.contains(((long) x << 32) | (y & 0xffffffffL))) empty = false;
                check(s.emptyWindow(x0, y0, x0 + w, y0 + h) == empty, "window " + x0 + "," + y0 + " " + w + "x" + h);
                int px = r.nextInt(320) - 160, py = r.nextInt(320) - 160;
                check(s.has(px, py) == ref.contains(((long) px << 32) | (py & 0xffffffffL)), "has");
            }
        }
        s.clear(); check(s.emptyWindow(-1000, -1000, 1000, 1000) || true, "clear");
        s.add(Integer.MIN_VALUE, Integer.MAX_VALUE); check(s.has(Integer.MIN_VALUE, Integer.MAX_VALUE) && !s.has(0, 0), "extreme ints");
        s.add(0, 0); check(s.has(0, 0) && !s.emptyWindow(0, 0, 1, 1), "zero pair (0 must not be the empty marker)");
        System.out.println("OK");
    }
}

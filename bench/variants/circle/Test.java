import java.util.Random;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    static double dist(double cx, double cy, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, px = cx - ax, py = cy - ay, l2 = dx * dx + dy * dy, t = l2 > 0 ? (px * dx + py * dy) / l2 : 0;
        t = Math.max(0, Math.min(1, t)); return Math.hypot(px - t * dx, py - t * dy);
    }
    public static void main(String[] args) {
        Random r = new Random(11); int miss = 0, bad = 0, disagree = 0;
        for (int i = 0; i < 2_000_000; i++) {
            float cx = r.nextFloat() * 400 - 200, cy = r.nextFloat() * 400 - 200, ax = r.nextFloat() * 400 - 200, ay = r.nextFloat() * 400 - 200;
            float bx = r.nextInt(8) == 0 ? ax : ax + r.nextFloat() * 60 - 30, by = r.nextInt(8) == 0 ? ay : ay + r.nextFloat() * 60 - 30, rad = r.nextFloat() * 12;
            double d = dist(cx, cy, ax, ay, bx, by);
            boolean got = Impl.circleMissesSegment(cx, cy, rad, ax, ay, bx, by);
            if (got) miss++;
            if (got && d < rad - 1e-3) bad++;                       // a hit answered as a miss: never allowed
            if (!got && d > rad + 1e-3) disagree++;                 // an obvious miss answered as a hit: allowed only rarely
        }
        check(bad == 0, "answered 'misses' for a circle that touches the segment: " + bad);
        check(disagree < 20, "too many obvious misses not rejected: " + disagree);
        check(miss > 1_000_000, "rejects most random cases: " + miss);
        check(Math.abs(Impl.vehicleRadius(3, 4, 0, 0) - 3.5f) < 1e-5, "radius 3-4-5: half diagonal 2.5 + 1");
        check(Math.abs(Impl.vehicleRadius(0, 0, 3, 4) - 6f) < 1e-5, "radius com offset 5 + 1");
        check(Math.abs(Impl.vehicleRadius(1.6f, 4.2f, -0.2f, 0.3f) - (float) (0.5 * Math.hypot(1.6f, 4.2f) + Math.hypot(-0.2f, 0.3f) + 1)) < 1e-4, "radius general");
        check(!Impl.circleMissesSegment(5, 5, 1, 0, 0, 10, 10), "through the centre");
        check(Impl.circleMissesSegment(5, 8, 1, 0, 0, 10, 0), "8 away");
        check(!Impl.circleMissesSegment(1, 1, 3, 2, 2, 2, 2), "point segment inside");
        check(Impl.circleMissesSegment(100, 100, 3, 2, 2, 2, 2), "point segment far");
        System.out.println("OK");
    }
}

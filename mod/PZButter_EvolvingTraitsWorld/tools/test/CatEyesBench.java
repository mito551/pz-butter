import etw.perf.CatEyes;

/**
 * ETW-2 shared microbench: the sum loop over a fixed synthetic grid. The substrate (fetch,
 * visibility, light, room) is identical for every implementation, so the deltas measured are
 * the open points: iteration order, square-fetch shape, accumulation. Real per-square cost is
 * dominated by IsoGridSquare calls that need the game; the controller's modprofile run decides
 * in the end.
 * Run: java -cp tools/java/out:<game>/projectzomboid.jar tools/test/CatEyesBench.java
 */
public class CatEyesBench {
    static final int R = 30, W = 2 * R + 1;
    static double blackhole;

    static final class Cell {
        final boolean visible, room;
        final float light;
        Cell(boolean v, float l, boolean r) { visible = v; light = l; room = r; }
    }

    /** substrate: one preallocated cell per offset; the index math here is fixed for all variants */
    static CatEyes.Grid grid(double nullFrac, double visibleFrac) {
        java.util.Random rnd = new java.util.Random(42);
        Cell[] cells = new Cell[W * W];
        for (int dx = -R; dx <= R; dx++)
            for (int dy = -R; dy <= R; dy++) {
                int i = (dx + R) * W + (dy + R);
                if (rnd.nextDouble() >= nullFrac) {
                    float l = new float[]{0.1f, 0.25f, 0.5f}[rnd.nextInt(3)];
                    cells[i] = new Cell(rnd.nextDouble() < visibleFrac, l, rnd.nextBoolean());
                }
            }
        return new CatEyes.Grid() {
            public Object at(int dx, int dy) { return cells[(dx + R) * W + (dy + R)]; }
            public boolean visible(Object sq, int playerNum) { return ((Cell) sq).visible; }
            public float light(Object sq, int playerNum) { return ((Cell) sq).light; }
            public boolean room(Object sq) { return ((Cell) sq).room; }
        };
    }

    static double median(long[] ns) {
        java.util.Arrays.sort(ns);
        return ns[ns.length / 2];
    }

    static void scenario(String name, CatEyes.Grid g, double ns) {
        final int CALLS = 50, WARMUP = 2, RUNS = 7;
        for (int w = 0; w < WARMUP; w++) for (int i = 0; i < CALLS; i++) blackhole += CatEyes.sum(g, R, ns, 0, true, false).sum;
        long[] runs = new long[RUNS];
        for (int r = 0; r < RUNS; r++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < CALLS; i++) blackhole += CatEyes.sum(g, R, ns, 0, true, false).sum;
            runs[r] = System.nanoTime() - t0;
        }
        System.out.printf("%s median=%.1f us/call (blackhole %.4f)%n", name, median(runs) / 1000.0 / CALLS, blackhole);
    }

    public static void main(String[] a) {
        scenario("S1-indoors   30% visible", grid(0.0, 0.30), 0.5);
        scenario("S2-edge       5% visible", grid(0.4, 0.05), 0.5);
        scenario("S3-bright     0% visible", grid(0.0, 0.00), 0.5);
    }
}

package pzbutter;

/**
 * SquareDefer's hot path: arrivals into the map, and a pick-plus-drain tick over 5,000 live buckets. Run from the
 * worktree root: javac -d /tmp/opencode/sqbench bench/pzbutter/SquareBench.java, then java -cp ... pzbutter.SquareBench
 */
public final class SquareBench {
    private SquareBench() {}

    static final class Sq {
        int x, y;
        Object chunk;
        Sq(int x, int y, Object c) { this.x = x; this.y = y; this.chunk = c; }
    }

    static final class Ch {
        final int wx, wy;
        Ch(int wx, int wy) { this.wx = wx; this.wy = wy; }
    }

    static final SquareQueue.Dead DEAD = (wx, wy) -> false;

    public static void main(String[] args) {
        java.util.List<Double> push = new java.util.ArrayList<>(), pick = new java.util.ArrayList<>();
        for (int round = 0; round < 3; round++) warm();
        for (int round = 0; round < 9; round++) {
            push.add(pushRun());
            pick.add(pickRun());
        }
        System.out.printf("push+drain %d squares over 800 chunks: median %.1f ns/square%n", 50_000, median(push));
        System.out.printf("pickN over 5,000 buckets: median %.1f us%n", median(pick) / 1000.0);
        System.out.printf("targets: < 1000 ns/square, < 500 us pickN%n");
    }

    static void warm() { pushRun(); pickRun(); }

    /** 50,000 arrivals over 800 chunks, drained every tick by a pick of 16 and pops of the bucket. */
    static double pushRun() {
        SquareQueue q = new SquareQueue();
        Ch[] chunks = new Ch[800];
        for (int i = 0; i < chunks.length; i++) chunks[i] = new Ch(i % 40, i / 40);
        long[] cand = new long[16];
        long t0 = System.nanoTime();
        int done = 0;
        for (int i = 0; i < 50_000; i++) {
            Ch c = chunks[i % 800];
            Sq s = new Sq(i & 63, (i >> 6) & 63, c);
            SquareQueue.Bucket b = q.bucketAt(c.wx, c.wy);
            q.pushTo(b, s);
            if ((i & 15) == 15) {
                int n = q.pickN(320, 320, 1, 0, 4000, cand, 16);
                for (int j = 0; j < n; j++) {
                    SquareQueue.Bucket p = q.get(cand[j]);
                    while (p != null && q.popFrom(p) != null) done++;
                }
            }
        }
        long ns = System.nanoTime() - t0;
        if (done < 0) throw new AssertionError();
        return ns / 50_000.0;
    }

    /** pickN alone over 5,000 buckets, each holding one square. */
    static double pickRun() {
        SquareQueue q = new SquareQueue();
        for (int i = 0; i < 5000; i++) {
            Ch c = new Ch(i % 100, i / 100);
            q.pushTo(q.bucketAt(c.wx, c.wy), new Sq(i & 63, (i >> 6) & 63, c));
        }
        long[] cand = new long[16];
        long t0 = System.nanoTime();
        int sum = 0;
        for (int r = 0; r < 200; r++) sum += q.pickN(320, 320 + r, 0, 1, 4000, cand, 16);
        long ns = System.nanoTime() - t0;
        if (sum < 0) throw new AssertionError();
        return ns / 200.0;
    }

    static double median(java.util.List<Double> v) {
        java.util.List<Double> s = new java.util.ArrayList<>(v);
        java.util.Collections.sort(s);
        return s.get(s.size() / 2);
    }
}

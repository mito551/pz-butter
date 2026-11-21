package pzbutter;

/** SquareQueue: per-chunk FIFO buckets, nearest-first picking, and the sweep that drops unloaded chunks. */
public final class SquareQueueTest {
    private SquareQueueTest() {}

    public static void run() {
        fifoWithinBucket();
        tailsAfterSquares();
        swapRemoveIdx();
        pushToDead();
        mapGrowth();
        pickNearestAndAhead();
        nearKeysRadius();
        anyKeyEmpty();
        sweepClamp();
        clearNullsAll();
    }

    static void fifoWithinBucket() {
        SquareQueue q = new SquareQueue();
        SquareQueue.Bucket b = q.bucketAt(1, 2);
        Object a = new Object(), bb = new Object(), c = new Object();
        assert q.pushTo(b, a) && q.pushTo(b, bb) && q.pushTo(b, c);
        assert q.depth == 3 : "depth " + q.depth;
        assert q.popFrom(b) == a && q.popFrom(b) == bb && q.popFrom(b) == c : "fifo";
        assert q.popFrom(b) == null;
        assert q.depth == 0 && q.n == 0 : "depth " + q.depth + " n " + q.n;
    }

    static void tailsAfterSquares() {
        SquareQueue q = new SquareQueue();
        SquareQueue.Bucket b = q.bucketAt(1, 2);
        Object s1 = new Object(), s2 = new Object(), ch = new Object();
        q.pushTo(b, s1);
        q.pushTail(ch, 1, 2);
        q.pushTo(b, s2);
        assert q.popFrom(b) == s1 && !q.lastPopTail : "square first";
        assert q.popFrom(b) == s2 && !q.lastPopTail : "both squares before a tail";
        assert q.popFrom(b) == ch && q.lastPopTail : "the tail last";
        assert q.popFrom(b) == null;
    }

    static void swapRemoveIdx() {
        SquareQueue q = new SquareQueue();
        q.pushTo(q.bucketAt(0, 0), new Object());
        q.pushTo(q.bucketAt(0, 1), new Object());
        q.pushTo(q.bucketAt(0, 2), new Object());
        assert q.dropBucket(SquareQueue.key(0, 0)) == 1 : "dropped one";
        assert q.get(SquareQueue.key(0, 2)) != null;
        assert q.get(SquareQueue.key(0, 2)).idx >= 0;
        for (int i = 0; i < q.n; i++) {
            SquareQueue.Bucket lb = q.liveAt(i);
            assert lb.idx == i : "idx " + lb.idx + " at " + i;
        }
        assert q.n == 2 && q.depth == 2 : "n " + q.n + " depth " + q.depth;
    }

    static void pushToDead() {
        SquareQueue q = new SquareQueue();
        SquareQueue.Bucket b = q.bucketAt(5, 5);
        q.pushTo(b, new Object());
        q.dropBucket(b.key);
        int before = q.depth;
        assert !q.pushTo(b, new Object()) : "a dead bucket takes nothing";
        assert q.depth == before : "depth unchanged, " + q.depth + " vs " + before;
    }

    static void mapGrowth() {
        SquareQueue q = new SquareQueue();
        for (int i = 0; i < 5000; i++) q.pushTo(q.bucketAt(i, i * 3), new Object());
        for (int i = 0; i < 5000; i++) assert q.get(SquareQueue.key(i, i * 3)) != null : "found " + i;
        for (int i = 0; i < 5000; i += 2) q.dropBucket(SquareQueue.key(i, i * 3));
        for (int i = 0; i < 5000; i++) {
            boolean live = q.get(SquareQueue.key(i, i * 3)) != null;
            assert live == (i % 2 == 1) : "live " + i + " = " + live;
        }
        assert q.n == 2500 : "n " + q.n;
    }

    static void pickNearestAndAhead() {
        SquareQueue q = new SquareQueue();
        q.pushTo(q.bucketAt(0, 0), new Object());
        q.pushTo(q.bucketAt(10, 0), new Object());
        q.pushTo(q.bucketAt(-10, 0), new Object());
        long[] out = new long[3];
        assert q.pickN(4, 4, 0, 0, 4000, out, 3) == 3;
        assert out[0] == SquareQueue.key(0, 0) : "nearest first";
        q.pickN(4, 4, 1, 0, 4000, out, 3);
        assert out[1] == SquareQueue.key(10, 0) : "ahead ranks before behind, got " + java.util.Arrays.toString(out);
        q.pickN(4, 4, -1, 0, 4000, out, 3);
        assert out[1] == SquareQueue.key(-10, 0) : "the other way round";
        assert q.pickN(4, 4, 0, 0, 4000, out, 1) == 1 : "max 1 writes one";
    }

    static void nearKeysRadius() {
        SquareQueue q = new SquareQueue();
        q.pushTo(q.bucketAt(0, 0), new Object());
        q.pushTo(q.bucketAt(10, 0), new Object());
        q.pushTo(q.bucketAt(-10, 0), new Object());
        long[] out = new long[q.n];
        assert q.nearKeys(4, 4, 24, out) == 1 : "only the bucket under the player";
        assert out[0] == SquareQueue.key(0, 0);
    }

    static void anyKeyEmpty() {
        SquareQueue q = new SquareQueue();
        assert q.anyKey() == SquareQueue.NONE;
        q.pushTo(q.bucketAt(3, 4), new Object());
        assert q.anyKey() == SquareQueue.key(3, 4);
    }

    static void sweepClamp() {
        SquareQueue q = new SquareQueue();
        for (int i = 0; i < 10; i++) q.pushTo(q.bucketAt(i, 0), new Object());
        SquareQueue.Dead even = (wx, wy) -> wx % 2 == 0;
        assert q.sweepStep(even, 100, 64) == 5 : "five unloaded chunks dropped";
        assert q.sweepNext == 0 : "sweepNext " + q.sweepNext;
        q.clear();
        for (int i = 0; i < 10; i++) q.pushTo(q.bucketAt(i, 0), new Object());
        assert q.sweepStep((wx, wy) -> false, 10, 4) == 0;
        assert q.sweepNext == 6 : "sweepNext " + q.sweepNext;
    }

    static void clearNullsAll() {
        SquareQueue q = new SquareQueue();
        SquareQueue.Bucket b = q.bucketAt(1, 1);
        q.pushTo(b, new Object());
        q.pushTail(new Object(), 1, 1);
        q.clear();
        assert q.n == 0 && q.depth == 0 && q.anyKey() == SquareQueue.NONE;
        assert b.dead : "a held bucket reports dead after a clear";
    }
}

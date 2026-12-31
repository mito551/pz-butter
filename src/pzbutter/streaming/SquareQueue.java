package pzbutter;

/**
 * Per-chunk FIFO queues behind a primitive open-addressing map, with nearest-first picking.
 * Lua owner thread only. Nothing is ever shrunk: capacity doubles and stays.
 */
final class SquareQueue {
    static final long NONE = Long.MIN_VALUE;

    private static final int MIN_CAP = 64;

    /** The queue for one chunk. Squares run in arrival order, then the chunk tail. */
    static final class Bucket {
        int wx, wy;
        Object[] items = new Object[16];
        int n, head;
        Object[] tails = new Object[2];
        int nt, tailHead;
        long key;
        int idx = -1;
        boolean dead;
    }

    /** Tells the sweep whether a chunk is gone. Implemented by the gate, so this class stays pure. */
    interface Dead {
        boolean test(int wx, int wy);
    }

    int n;
    int depth;
    boolean lastPopTail;
    int sweepNext;

    private long[] keys = new long[MIN_CAP];
    private Bucket[] vals = new Bucket[MIN_CAP];
    private int size;
    private Bucket[] list = new Bucket[MIN_CAP];
    private double[] scratch = new double[16];
    private long[] scratchKeys = new long[16];

    SquareQueue() { java.util.Arrays.fill(keys, NONE); }

    static long key(int wx, int wy) { return wx * 1_000_000L + wy; }

    Bucket bucketAt(int wx, int wy) {
        long k = key(wx, wy);
        Bucket b = find(k);
        if (b != null) return b;
        if ((size + 1) * 2 > keys.length) grow();
        int mask = keys.length - 1;
        int i = slotOf(k, mask);
        while (keys[i] != NONE) i = (i + 1) & mask;
        keys[i] = k;
        b = new Bucket();
        b.wx = wx;
        b.wy = wy;
        b.key = k;
        b.idx = n;
        vals[i] = b;
        if (n == list.length) list = java.util.Arrays.copyOf(list, n * 2);
        list[n++] = b;
        size++;
        return b;
    }

    Bucket get(long key) { return find(key); }

    Bucket liveAt(int i) { return list[i]; }

    boolean pushTo(Bucket b, Object square) {
        if (b == null || b.dead) return false;
        if (b.n == b.items.length) b.items = java.util.Arrays.copyOf(b.items, b.items.length * 2);
        b.items[b.n++] = square;
        depth++;
        return true;
    }

    void pushTail(Object chunk, int wx, int wy) {
        Bucket b = bucketAt(wx, wy);
        if (b.nt == b.tails.length) b.tails = java.util.Arrays.copyOf(b.tails, b.tails.length * 2);
        b.tails[b.nt++] = chunk;
        depth++;
    }

    /** Next square, then the chunk tail; null when the bucket is dead or empty. Empties the bucket when it runs out. */
    Object popFrom(Bucket b) {
        if (b == null || b.dead) return null;
        if (b.head < b.n) {
            Object o = b.items[b.head];
            b.items[b.head++] = null;
            lastPopTail = false;
            depth--;
            if (b.head == b.n && b.tailHead == b.nt) removeBucket(b);
            return o;
        }
        if (b.tailHead < b.nt) {
            Object o = b.tails[b.tailHead];
            b.tails[b.tailHead++] = null;
            lastPopTail = true;
            depth--;
            if (b.tailHead == b.nt && b.head == b.n) removeBucket(b);
            return o;
        }
        return null;
    }

    /**
     * The {@code max} nearest live chunks, best first. Chunk centres are in square units, and a heading
     * subtracts from the score for chunks ahead of it so the drive keeps loading forward.
     */
    int pickN(double px, double py, double hx, double hy, double bonus, long[] out, int max) {
        singleX[0] = px; singleY[0] = py;
        return pickNMulti(singleX, singleY, 1, 0, hx, hy, bonus, out, max);
    }

    private final double[] singleX = new double[1], singleY = new double[1];

    /** Multi-player variant of {@link #pickN}: minimum squared distance to any local player, minus heading bonus from {@code headIdx}. */
    int pickNMulti(double[] px, double[] py, int np, int headIdx, double hx, double hy, double bonus, long[] out, int max) {
        if (max <= 0 || np <= 0) return 0;
        if (scratch.length < max) { scratch = new double[max]; scratchKeys = new long[max]; }
        int kept = 0;
        int hi = Math.max(0, Math.min(headIdx, np - 1));
        for (int i = 0; i < n; i++) {
            Bucket b = list[i];
            double cx = b.wx * 8 + 4, cy = b.wy * 8 + 4;
            double d2 = Double.MAX_VALUE;
            for (int p = 0; p < np; p++) {
                double dx = cx - px[p], dy = cy - py[p];
                double pd2 = dx * dx + dy * dy;
                if (pd2 < d2) d2 = pd2;
            }
            double score = d2;
            if ((hx != 0 || hy != 0)) {
                double hdx = cx - px[hi], hdy = cy - py[hi];
                double hd2 = hdx * hdx + hdy * hdy;
                if (hd2 > 0) {
                    double ahead = (hdx * hx + hdy * hy) / Math.sqrt(hd2);
                    if (ahead > 0) score -= ahead * bonus;
                }
            }
            if (kept == max && score >= scratch[kept - 1]) continue;
            int at = kept < max ? kept++ : max - 1;
            while (at > 0 && scratch[at - 1] > score) { scratch[at] = scratch[at - 1]; scratchKeys[at] = scratchKeys[at - 1]; at--; }
            scratch[at] = score;
            scratchKeys[at] = b.key;
        }
        System.arraycopy(scratchKeys, 0, out, 0, kept);
        return kept;
    }

    /** True when bucket {@code b}'s centre is within {@code r} squares of any local player. */
    static boolean isUrgent(Bucket b, double[] px, double[] py, int np, double r) {
        if (b == null || np <= 0 || r <= 0) return false;
        double cx = b.wx * 8 + 4, cy = b.wy * 8 + 4, r2 = r * r;
        for (int p = 0; p < np; p++) {
            double dx = cx - px[p], dy = cy - py[p];
            if (dx * dx + dy * dy <= r2) return true;
        }
        return false;
    }

    /** True when any queued bucket is within {@code r} squares of any local player. */
    boolean hasUrgent(double[] px, double[] py, int np, double r) {
        if (n == 0 || np <= 0 || r <= 0) return false;
        double r2 = r * r;
        for (int i = 0; i < n; i++) {
            Bucket b = list[i];
            double cx = b.wx * 8 + 4, cy = b.wy * 8 + 4;
            for (int p = 0; p < np; p++) {
                double dx = cx - px[p], dy = cy - py[p];
                if (dx * dx + dy * dy <= r2) return true;
            }
        }
        return false;
    }

    /** Every live key whose chunk centre is within {@code r} squares; caller sizes {@code out} to {@code n}. */
    int nearKeys(double px, double py, double r, long[] out) {
        singleX[0] = px; singleY[0] = py;
        return nearKeysMulti(singleX, singleY, 1, r, out);
    }

    /** Multi-player exit-flush lookup: every live key within {@code r} squares of any local player. */
    int nearKeysMulti(double[] px, double[] py, int np, double r, long[] out) {
        if (np <= 0) return 0;
        double r2 = r * r;
        int k = 0;
        for (int i = 0; i < n && k < out.length; i++) {
            Bucket b = list[i];
            double cx = b.wx * 8 + 4, cy = b.wy * 8 + 4;
            for (int p = 0; p < np; p++) {
                double dx = cx - px[p], dy = cy - py[p];
                if (dx * dx + dy * dy <= r2) { out[k++] = b.key; break; }
            }
        }
        return k;
    }

    long anyKey() { return n == 0 ? NONE : list[0].key; }

    /** Drops one bucket: marks it dead, nulls its arrays, and returns how many items it held. */
    int dropBucket(long key) {
        Bucket b = find(key);
        if (b == null) return 0;
        int held = (b.n - b.head) + (b.nt - b.tailHead);
        removeBucket(b);
        return held;
    }

    /**
     * Walks at most {@code count} live slots downward from {@code from}, dropping the chunks {@code dead}
     * reports. Downward order keeps the swap-remove from moving a bucket not yet visited into a visited slot.
     */
    int sweepStep(Dead dead, int from, int count) {
        int cursor = Math.min(from, n);
        int start = cursor - 1;
        int stop = Math.max(0, cursor - count);
        int dropped = 0;
        for (int i = start; i >= stop && i >= 0; i--) {
            Bucket b = list[i];
            if (dead.test(b.wx, b.wy)) dropped += dropBucket(b.key);
        }
        sweepNext = Math.max(0, stop);
        if (sweepNext > n) sweepNext = n;
        return dropped;
    }

    void clear() {
        for (int i = 0; i < n; i++) release(list[i]);
        java.util.Arrays.fill(list, 0, n, null);
        n = 0;
        depth = 0;
        size = 0;
        sweepNext = 0;
        java.util.Arrays.fill(keys, NONE);
        java.util.Arrays.fill(vals, null);
    }

    private void release(Bucket b) {
        b.dead = true;
        b.idx = -1;
        b.items = new Object[0];
        b.tails = new Object[0];
        b.n = b.head = b.nt = b.tailHead = 0;
    }

    private void removeBucket(Bucket b) {
        int i = b.idx;
        if (i < 0) return;
        depth -= (b.n - b.head) + (b.nt - b.tailHead);
        int last = --n;
        list[i] = list[last];
        list[last] = null;
        if (list[i] != null) list[i].idx = i;
        release(b);
        delete(b.key);
    }

    private Bucket find(long key) {
        int mask = keys.length - 1;
        int i = slotOf(key, mask);
        while (true) {
            long k = keys[i];
            if (k == NONE) return null;
            if (k == key) return vals[i];
            i = (i + 1) & mask;
        }
    }

    private void delete(long key) {
        int mask = keys.length - 1;
        int i = slotOf(key, mask);
        while (keys[i] != key) i = (i + 1) & mask;
        // Backward shift: pull each following entry of the cluster back into the hole.
        int j = i;
        while (true) {
            j = (j + 1) & mask;
            if (keys[j] == NONE) break;
            int home = slotOf(keys[j], mask);
            boolean movable = j > i ? (home <= i || home > j) : (home <= i && home > j);
            if (movable) {
                keys[i] = keys[j];
                vals[i] = vals[j];
                i = j;
            }
        }
        keys[i] = NONE;
        vals[i] = null;
        size--;
    }

    private void grow() {
        long[] oldKeys = keys;
        Bucket[] oldVals = vals;
        keys = new long[oldKeys.length * 2];
        vals = new Bucket[keys.length];
        java.util.Arrays.fill(keys, NONE);
        int mask = keys.length - 1;
        for (int i = 0; i < oldKeys.length; i++) {
            long k = oldKeys[i];
            if (k == NONE) continue;
            int j = slotOf(k, mask);
            while (keys[j] != NONE) j = (j + 1) & mask;
            keys[j] = k;
            vals[j] = oldVals[i];
        }
    }

    private static int slotOf(long key, int mask) {
        return (int) ((key * 0x9E3779B97F4A7C15L) >>> 32) & mask;
    }
}

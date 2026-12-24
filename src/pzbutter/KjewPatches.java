package pzbutter;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * KJ Every Wall 3D mod speedup (C-312): vptw.Reveals.close(boolean[], int) is a morphological closing (dilate, then erode, square of
 * side 2r+1) written as brute force, about 1 ms per new piece of wall art on the game thread and up to about 12 ms per layout on a
 * Viewpoint cook thread. {@link #close} gives the same result from one long per row. The swap is shadow-checked: the first 16 calls and
 * every 64th after them also run the original and compare, and a difference turns the swap off for the session.
 */
@Uses({"modKJEveryWall3D"})
@On(Threads.Kind.ANY)
public final class KjewPatches {
    private KjewPatches() {}

    static final int COLS = 64, ROWS = 192, CELLS = COLS * ROWS;
    static final int FIRST_CHECKS = 16, CHECK_EVERY = 64, MAX_R = 32;

    static final AddonGate GATE = new AddonGate(Addons.KJEW, "close");

    public static final AtomicLong calls = new AtomicLong(), fastCalls = new AtomicLong(), checks = new AtomicLong(),
        mismatches = new AtomicLong(), origNanos = new AtomicLong(), oursNanos = new AtomicLong();

    /** A call that also runs the original: what to compare against and when it started. */
    record Check(boolean[] grid, int r, long t0) {}

    private static final ThreadLocal<long[][]> SCRATCH = ThreadLocal.withInitial(() -> new long[4][ROWS]);

    /**
     * The closing of g (64 x 192 cells, cell (x, y) at y * 64 + x) with a square of side 2r+1: a cell is set when every in-bounds
     * dilated cell around it is set; cells outside the grid count as false when dilating and are ignored when eroding.
     * Requires g.length == CELLS and 0 <= r <= MAX_R. Returns a new array, g is not touched.
     * Uses O(log r) horizontal bit-doubling and O(ROWS) van Herk/Gil-Werman vertical sliding OR/AND with reusable scratch.
     */
    static boolean[] close(boolean[] g, int r) {
        if (r == 0) return g.clone();
        long[][] sc = SCRATCH.get();
        long[] h = sc[0], pref = sc[1], suff = sc[2], e = sc[3];
        // 1. Pack rows to longs + O(log r) horizontal dilate (outside = 0)
        for (int y = 0; y < ROWS; y++) {
            int base = y << 6;
            long b = 0L;
            for (int x = 0; x < COLS; x++) if (g[base + x]) b |= 1L << x;
            if (b != 0L && b != -1L) {
                int done = 0;
                while (done < r) {
                    int step = Math.min(done + 1, r - done);
                    b |= (b << step) | (b >>> step);
                    done += step;
                }
            }
            h[y] = b;
        }
        // 2. O(ROWS) van Herk vertical dilate + O(log r) horizontal erode (outside = 1)
        int w = (r << 1) + 1;
        for (int start = 0; start < ROWS; start += w) {
            int end = Math.min(ROWS, start + w) - 1;
            long acc = 0L;
            for (int y = start; y <= end; y++) { acc |= h[y]; pref[y] = acc; }
            acc = 0L;
            for (int y = end; y >= start; y--) { acc |= h[y]; suff[y] = acc; }
        }
        for (int y = 0; y < ROWS; y++) {
            int lo = y - r, hi = y + r;
            long d;
            if (lo <= 0) d = pref[Math.min(ROWS - 1, hi)];
            else if (hi >= ROWS - 1) d = (lo / w == (ROWS - 1) / w) ? suff[lo] : (suff[lo] | pref[ROWS - 1]);
            else d = suff[lo] | pref[hi];
            if (d != 0L && d != -1L) {
                int done = 0;
                while (done < r) {
                    int step = Math.min(done + 1, r - done);
                    long lm = (1L << step) - 1L;
                    long rm = -1L << (COLS - step);
                    d &= ((d << step) | lm) & ((d >>> step) | rm);
                    done += step;
                }
            }
            e[y] = d;
        }
        // 3. O(ROWS) van Herk vertical erode + sparse unpack
        for (int start = 0; start < ROWS; start += w) {
            int end = Math.min(ROWS, start + w) - 1;
            long acc = -1L;
            for (int y = start; y <= end; y++) { acc &= e[y]; pref[y] = acc; }
            acc = -1L;
            for (int y = end; y >= start; y--) { acc &= e[y]; suff[y] = acc; }
        }
        boolean[] out = new boolean[CELLS];
        for (int y = 0; y < ROWS; y++) {
            int lo = y - r, hi = y + r;
            long o;
            if (lo <= 0) o = pref[Math.min(ROWS - 1, hi)];
            else if (hi >= ROWS - 1) o = (lo / w == (ROWS - 1) / w) ? suff[lo] : (suff[lo] & pref[ROWS - 1]);
            else o = suff[lo] & pref[hi];
            if (o == 0L) continue;
            int base = y << 6;
            if (o == -1L) { Arrays.fill(out, base, base + COLS, true); continue; }
            while (o != 0L) {
                int x = Long.numberOfTrailingZeros(o);
                out[base + x] = true;
                o &= o - 1L;
            }
        }
        return out;
    }

    /** The target's entry: null runs the original, a boolean[] is our result (the original is skipped), a Check runs both. */
    public static Object enter(boolean[] grid, int r) {
        try {
            if (!GATE.on || grid == null || grid.length != CELLS || r < 0 || r > MAX_R) return null;
            long n = calls.getAndIncrement();
            if (n < FIRST_CHECKS || n % CHECK_EVERY == 0) return new Check(grid, r, System.nanoTime());
            fastCalls.incrementAndGet();
            return close(grid, r);
        } catch (Throwable t) {
            GATE.fail(t);
            return null;
        }
    }

    /** The target's exit: ret is the original's result (null when it was skipped), f what enter returned. */
    public static boolean[] exit(boolean[] ret, Object f) {
        try {
            if (f instanceof boolean[] ours) return ours;
            if (!(f instanceof Check c) || ret == null) return ret;
            long t1 = System.nanoTime();
            boolean[] mine = close(c.grid(), c.r());
            long t2 = System.nanoTime();
            if (!Arrays.equals(mine, ret)) {
                mismatches.incrementAndGet();
                GATE.off("close differs from KJEveryWall3D's own result (r=" + c.r() + ")");
                return ret;
            }
            origNanos.addAndGet(t1 - c.t0());
            oursNanos.addAndGet(t2 - t1);
            if (checks.incrementAndGet() == FIRST_CHECKS)
                Log.say(Addons.KJEW.tag + ": close: " + FIRST_CHECKS + " checks equal; KJEveryWall3D's close " + origNanos.get() / FIRST_CHECKS / 1000
                    + " us, ours " + oursNanos.get() / FIRST_CHECKS / 1000 + " us (average)");
            return ret;
        } catch (Throwable t) {
            GATE.fail(t);
            return ret;
        }
    }

    static void resetForTest() {
        for (AtomicLong a : new AtomicLong[] {calls, fastCalls, checks, mismatches, origNanos, oursNanos}) a.set(0);
        Addons.KJEW.resetForTest();
    }

    /** vptw.Reveals.close: ours instead of the brute force (exit runs even when enter skips the target, as in ShelfPatches.DrawAdd). */
    @Patch(className = "vptw.Reveals", methodName = "close")
    public static class Close {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object grid, @Patch.Argument(1) int r, @Patch.Local("f") Object f) {
            f = KjewPatches.enter((boolean[]) grid, r);
            return f instanceof boolean[];
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean[] ret, @Patch.Local("f") Object f) {
            ret = KjewPatches.exit(ret, f);
        }
    }
}

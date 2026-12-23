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

    /**
     * The closing of g (64 x 192 cells, cell (x, y) at y * 64 + x) with a square of side 2r+1: a cell is set when every in-bounds
     * dilated cell around it is set; cells outside the grid count as false when dilating and are ignored when eroding.
     * Requires g.length == CELLS and 0 <= r <= MAX_R. Returns a new array, g is not touched.
     */
    static boolean[] close(boolean[] g, int r) {
        long[] h = new long[ROWS], d = new long[ROWS], e = new long[ROWS];
        for (int y = 0; y < ROWS; y++) {
            long b = 0;
            for (int x = 0; x < COLS; x++) if (g[y * COLS + x]) b |= 1L << x;
            long o = b;
            for (int k = 1; k <= r; k++) o |= (b << k) | (b >>> k);   // dilate across: outside = 0
            h[y] = o;
        }
        for (int y = 0; y < ROWS; y++) {                              // dilate down, rows clipped to the grid
            long o = 0;
            for (int j = Math.max(0, y - r), to = Math.min(ROWS - 1, y + r); j <= to; j++) o |= h[j];
            d[y] = o;
        }
        for (int y = 0; y < ROWS; y++) {                              // erode across: outside = 1
            long b = d[y], o = b;
            for (int k = 1; k <= r; k++) o &= ((b << k) | ((1L << k) - 1)) & ((b >>> k) | (-1L << (COLS - k)));
            e[y] = o;
        }
        boolean[] out = new boolean[CELLS];
        for (int y = 0; y < ROWS; y++) {                              // erode down, rows clipped to the grid
            long o = -1L;
            for (int j = Math.max(0, y - r), to = Math.min(ROWS - 1, y + r); j <= to; j++) o &= e[j];
            for (int x = 0; x < COLS; x++) out[y * COLS + x] = (o >>> x & 1L) != 0;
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

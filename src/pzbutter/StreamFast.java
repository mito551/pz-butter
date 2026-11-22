package pzbutter;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Plan 31 phase D helpers (world streaming, world load). Pure functions; the rewrites that call them are in StreamRewrites. */
public final class StreamFast {
    private StreamFast() {}

    // ---- D11 kidsRoomMemo ----

    private static final java.util.concurrent.atomic.AtomicReference<Thread> KIDS_OWNER = new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.IdentityHashMap<Object, Boolean> KIDS = new java.util.IdentityHashMap<>();
    private static int kidsDepth;   // owner thread only

    /** RBTrashed.randomizeBuilding starts: the first thread in owns the pass; another thread's pass runs stock. */
    public static void kidsBegin() {
        Thread t = Thread.currentThread();
        if (KIDS_OWNER.get() == t) kidsDepth++;
        else if (KIDS_OWNER.compareAndSet(null, t)) { KIDS.clear(); kidsDepth = 1; }
    }

    /** The pass ends (also on a throw): the memo is dropped with the outermost end. */
    public static void kidsEnd() {
        if (KIDS_OWNER.get() != Thread.currentThread() || kidsDepth == 0) return;
        if (--kidsDepth == 0) { KIDS.clear(); KIDS_OWNER.set(null); }
    }

    /** RoomDef.isKidsRoom in a pass: the stored answer (1 or 0), or -1 to run the stock scan and store its result. */
    public static int kidsAnswer(Object room) {
        if (KIDS_OWNER.get() != Thread.currentThread()) return -1;
        Boolean b = KIDS.get(room);
        return b == null ? -1 : b ? 1 : 0;
    }

    public static void kidsStore(Object room, boolean answer) {
        if (KIDS_OWNER.get() == Thread.currentThread()) KIDS.put(room, answer);
    }

    // ---- D10 zoneEdgePrefilter ----

    /** An edge whose box (grown by a tile) misses the segment's box cannot be hit: Zone's edge arithmetic is skipped for it. */
    public static boolean edgeOutside(float x0, float y0, float x1, float y1, float px, float py, float qx, float qy) {
        return Math.max(x0, x1) + 1.0f < Math.min(px, qx) || Math.min(x0, x1) - 1.0f > Math.max(px, qx)
            || Math.max(y0, y1) + 1.0f < Math.min(py, qy) || Math.min(y0, y1) - 1.0f > Math.max(py, qy);
    }

    // ---- D8 worldgenPatternCache ----

    private static final ConcurrentHashMap<String, Pattern> GLOBS = new ConcurrentHashMap<>();

    /** The stock rewrite of one glob (without a leading '!') into a regex. */
    static String regexOf(String glob) {
        return ("^" + glob).replace(".", "\\.").replace("*", ".*").replace("?", ".?");
    }

    /**
     * WorldGenUtils.canPlace(globs, floor): the last glob that matches decides; a leading '!' makes a match mean "no". Stock rewrites each glob
     * and compiles it on every call (String.matches); the compiled pattern is kept per glob string.
     */
    public static boolean canPlace(List<String> globs, String floor) {
        boolean result = false;
        for (String g : globs) {
            boolean positive = true;
            if (g.startsWith("!")) { positive = false; g = g.substring(1); }
            Pattern p = GLOBS.get(g);
            if (p == null) { p = Pattern.compile(regexOf(g)); GLOBS.put(g, p); }
            if (p.matcher(floor).matches()) result = positive;
        }
        return result;
    }
}

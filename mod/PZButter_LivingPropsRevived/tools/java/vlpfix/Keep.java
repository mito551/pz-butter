package vlpfix;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Plan 13 F8: the verdict of Hooks.shouldKeep(name, a, b, c) depends on nothing but its four arguments, and the target
 * matches a regular expression for every call. Remembered per (name, flags); a miss leaves the target's own answer to be stored.
 */
public final class Keep {
    private Keep() {}

    static final int MAX = 4096;   // overlay names are a small closed set; a runaway key space just starts over
    @SuppressWarnings("unchecked")
    private static final ConcurrentHashMap<String, Boolean>[] seen = new ConcurrentHashMap[8];
    static { for (int i = 0; i < seen.length; i++) seen[i] = new ConcurrentHashMap<>(); }

    private static int bits(boolean a, boolean b, boolean c) { return (a ? 1 : 0) | (b ? 2 : 0) | (c ? 4 : 0); }

    /** The remembered verdict, or null (also for a null name, which the target answers itself). Never throws. */
    public static Boolean get(String name, boolean a, boolean b, boolean c) {
        try { return name == null ? null : seen[bits(a, b, c)].get(name); } catch (Throwable t) { return null; }
    }

    public static void put(String name, boolean a, boolean b, boolean c, boolean verdict) {
        try {
            if (name == null) return;
            var m = seen[bits(a, b, c)];
            if (m.size() >= MAX) m.clear();
            m.put(name, verdict);
        } catch (Throwable t) { /* a missed store only costs a re-match */ }
    }

    static void reset() { for (var m : seen) m.clear(); }
}

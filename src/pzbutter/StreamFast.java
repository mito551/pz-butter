package pzbutter;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Plan 31 phase D helpers (world streaming, world load). Pure functions; the rewrites that call them are in StreamRewrites. */
public final class StreamFast {
    private StreamFast() {}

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

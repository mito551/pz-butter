package pzbutter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * luaAdvise: once a minute, names the handlers that cost more than luaAdviseMs ms per second of Lua time,
 * at most five lines and one line per handler per session. Advice only; it never skips a call.
 */
final class LuaAdvice {
    static final int MAX_LINES = 5;

    private LuaAdvice() {}

    /** A profiler's wrapper file (PeePee's performanceprofilercore.lua): every handler it wraps reports under this one path, so a rule for it would throttle all of them. */
    static boolean profilerWrapper(String path) {
        return path != null && path.toLowerCase(Locale.ROOT).contains("performanceprofiler");
    }

    /** The mod folder in a handler path, "vanilla" under the game's media/lua, "unknown" otherwise. */
    static String modOf(String path) {
        if (path == null || path.isEmpty()) return "unknown";
        String p = path.replace('\\', '/');
        int at = p.indexOf("/mods/");
        if (at >= 0) {
            int from = at + 6;
            int to = p.indexOf('/', from);
            if (to > from) return p.substring(from, to);
        }
        if (p.startsWith("mods/")) {
            int to = p.indexOf('/', 5);
            if (to > 5) return p.substring(5, to);
        }
        if (p.contains("/media/lua/") || p.startsWith("media/lua/")) return "vanilla";
        return "unknown";
    }

    /**
     * One line per handler over {@code budgetMs} ms per second, costliest first, at most {@link #MAX_LINES};
     * each key is added to {@code alreadyTold} so a second minute does not repeat it.
     */
    static List<String> advise(Collection<LuaTiming.Stat> minute, double seconds, int budgetMs, Set<String> alreadyTold) {
        return advise(minute, seconds, budgetMs, alreadyTold, new ArrayList<>());
    }

    /** As above; {@code named} gains each handler a line names (luaBudgetAuto turns them into rules). */
    static List<String> advise(Collection<LuaTiming.Stat> minute, double seconds, int budgetMs, Set<String> alreadyTold,
                               List<LuaTiming.Stat> named) {
        double s = Math.max(1e-9, seconds);
        List<LuaTiming.Stat> over = new ArrayList<>();
        for (LuaTiming.Stat st : minute) {
            double msPerSec = st.ns / 1e6 / s;
            if (msPerSec <= budgetMs || profilerWrapper(st.file)) continue;
            if (alreadyTold.contains(st.file + ":" + st.line + "|" + st.event)) continue;
            over.add(st);
        }
        over.sort(Comparator.comparingDouble((LuaTiming.Stat st) -> st.ns).reversed());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < over.size() && i < MAX_LINES; i++) {
            LuaTiming.Stat st = over.get(i);
            alreadyTold.add(st.file + ":" + st.line + "|" + st.event);
            named.add(st);
            out.add(String.format(Locale.ROOT, "lua advise: %s %s:%d on %s: %s ms/s in %s calls/s (over %d ms/s)",
                modOf(st.file), st.file, st.line, st.event, Fmt.f1(st.ns / 1e6 / s), Fmt.f1(st.calls / s), budgetMs));
        }
        return out;
    }
}

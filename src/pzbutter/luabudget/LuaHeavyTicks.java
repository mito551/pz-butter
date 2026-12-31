package pzbutter;

import java.util.IdentityHashMap;
import java.util.Locale;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;
import zombie.Lua.Event;

/**
 * luaHeavyTicks (G2): learns heavy mod {@code OnTick}/{@code OnTickEvenPaused} handlers at runtime and holds them to a
 * fixed cadence (80 ms, or 100 ms for {@code lua/server/} files) while driving with chunks arriving and frame time above
 * {@code luaHeavyTicksMs} (hysteresis release 2 ms lower). Also provides shared {@code driveSkipMods} CSV parsing for
 * SquareDefer and heavy-tick exemptions.
 */
@On(Threads.Kind.MAIN)
public final class LuaHeavyTicks {
    private LuaHeavyTicks() {}

    public static final Guard guard = new Guard("luaHeavyTicks");
    static final int LEARN_RUNS = 15;
    static final double HEAVY_MS = 0.5;
    static final double UNHEAVY_MS = HEAVY_MS * 0.6;
    static final long CADENCE_MS = 80L;
    static final long SERVER_CADENCE_MS = 100L;
    static final double MAX_WAIT_FACTOR = 1.6;
    static final double BUDGET_HEADROOM = 1.1;

    static final String[] FIXED_SKIP = { "tsarslib", "damnlib", "brdm", "hordeflow", "ironfang", "driveflow" };

    static final class Entry {
        final String path;
        final boolean eligible;
        final boolean serverFile;
        boolean heavy;
        int runs;
        double avgMs;
        long lastRunMs = -1L;
        long held;

        Entry(String path, boolean eligible, boolean serverFile) {
            this.path = path;
            this.eligible = eligible;
            this.serverFile = serverFile;
        }
    }

    private static final IdentityHashMap<Prototype, Entry> entries = new IdentityHashMap<>();
    static String[] userSkip = new String[0];
    static double thresholdMs = 15.0;
    static double smoothFrameMs;
    static boolean active;
    static double frameBudgetMs, frameSpentMs;
    static long lastFrameNo = -1L;
    static int heavyCount;
    static java.util.function.BooleanSupplier driveProbe = LuaBudget::isDrivingWithQueue;
    static java.util.function.LongSupplier wallMs = System::currentTimeMillis;

    static { WorldExit.join("luaHeavyTicks", LuaHeavyTicks::reset).holds(entries::size); }

    static void init() {
        try {
            guard.on = Settings.enabled && Settings.flag("luaHeavyTicks");
            thresholdMs = effectiveThresholdMs();
            userSkip = parseSkipMods(Settings.text("driveSkipMods"));
            reset();
        } catch (Throwable t) {
            guard.fail(t);
            guard.on = false;
        }
    }

    static double effectiveThresholdMs() {
        return SquareDefer.presetHeavyTicksMs(Settings.num("driveStrength"), Settings.num("luaHeavyTicksMs"));
    }

    static void reset() {
        entries.clear();
        smoothFrameMs = 0.0;
        active = false;
        frameBudgetMs = frameSpentMs = 0.0;
        lastFrameNo = -1L;
        heavyCount = 0;
    }

    static void resetForTest() {
        reset();
        guard.on = false;
        thresholdMs = 15.0;
        userSkip = new String[0];
        driveProbe = LuaBudget::isDrivingWithQueue;
        wallMs = System::currentTimeMillis;
    }

    /** Parses comma-separated mod folder names into trimmed lower-case tokens. Shared with SquareDefer (G6). */
    static String[] parseSkipMods(String csv) {
        if (csv == null || csv.isBlank()) return new String[0];
        String[] parts = csv.split(",");
        int n = 0;
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i].trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) parts[n++] = t;
        }
        return n == parts.length ? parts : java.util.Arrays.copyOf(parts, n);
    }

    /** Normalizes separators and lower-cases a Lua file path. */
    static String normPath(String path) {
        return path == null ? "" : path.replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    static boolean matchesSkipMod(String normLowerPath, String[] list) {
        if (normLowerPath == null || normLowerPath.isEmpty() || list == null || list.length == 0) return false;
        for (String m : list) {
            if (!m.isEmpty() && normLowerPath.contains(m)) return true;
        }
        return false;
    }

    static boolean isTargetEvent(String eventName) {
        return "OnTick".equals(eventName) || "OnTickEvenPaused".equals(eventName);
    }

    /** Pure eligibility check: only OnTick/OnTickEvenPaused under /mods/, not in fixed or user skip lists. */
    static boolean eligible(String eventName, String filePath, String[] skipMods) {
        if (!isTargetEvent(eventName)) return false;
        String p = normPath(filePath);
        if (!p.contains("/mods/")) return false;
        if (matchesSkipMod(p, FIXED_SKIP)) return false;
        return !matchesSkipMod(p, skipMods);
    }

    static long cadenceMs(boolean serverFile) { return serverFile ? SERVER_CADENCE_MS : CADENCE_MS; }

    /** Updates smoothed frame time and hysteresis gate (engage > thresholdMs, release < thresholdMs - 2). */
    static boolean updateGate(double frameMs, boolean driving, double engageMs) {
        if (frameMs > 0.0 && frameMs < 1000.0) {
            smoothFrameMs = smoothFrameMs == 0.0 ? frameMs : smoothFrameMs * 0.85 + frameMs * 0.15;
        }
        double releaseMs = Math.max(1.0, engageMs - 2.0);
        if (!driving) active = false;
        else if (!active && smoothFrameMs > engageMs) active = true;
        else if (active && smoothFrameMs < releaseMs) active = false;
        return active;
    }

    /** Pure cadence & per-frame cost-budget decision. */
    static boolean decideHold(boolean heavy, boolean isActive, boolean hasBudgetRule,
                              long waitedMs, long cadence, double spentMs, double budgetMs) {
        if (!heavy || !isActive || hasBudgetRule) return false;
        if (waitedMs < 0L) return false;   // never ran yet
        long hardMax = (long) (cadence * MAX_WAIT_FACTOR);
        if (waitedMs >= hardMax) return false;
        if (waitedMs < cadence) return true;
        return budgetMs > 0.0 && spentMs >= budgetMs;
    }

    /** Updates learned EMA and heavy flag for one observed handler execution. */
    static void learn(Entry e, long ns) {
        if (e == null || !e.eligible || ns < 0L) return;
        double ms = ns / 1e6;
        e.runs++;
        e.avgMs = e.runs == 1 ? ms : e.avgMs + (ms - e.avgMs) * 0.125;
        if (!e.heavy && e.runs >= LEARN_RUNS && e.avgMs >= HEAVY_MS) {
            e.heavy = true;
            heavyCount++;
        } else if (e.heavy && e.avgMs < UNHEAVY_MS) {
            e.heavy = false;
            if (heavyCount > 0) heavyCount--;
        }
    }

    private static Entry entryFor(Prototype p, String eventName) {
        Entry e = entries.get(p);
        if (e != null) return e;
        String file = GameCompat.label(p);
        String norm = normPath(file);
        boolean ok = eligible(eventName, norm, userSkip);
        e = new Entry(norm, ok, norm.contains("/lua/server/"));
        entries.put(p, e);
        return e;
    }

    /** Called once per frame on first heavy-tick check to refresh gate and per-frame cost budget. */
    private static void noteFrame(double frameMs) {
        long f = FrameClock.frameNo;
        if (f == lastFrameNo) return;
        lastFrameNo = f;
        frameSpentMs = 0.0;
        boolean driving = driveProbe.getAsBoolean();
        if (!updateGate(frameMs, driving, thresholdMs) || heavyCount <= 0) {
            frameBudgetMs = 0.0;
            return;
        }
        double fm = frameMs > 0.0 ? Math.min(frameMs, 250.0) : 16.67;
        double sum = 0.0;
        for (Entry e : entries.values()) {
            if (e.heavy) sum += e.avgMs * fm / cadenceMs(e.serverFile);
        }
        frameBudgetMs = BUDGET_HEADROOM * sum;
    }

    /** Called from LuaTiming.record when luaHeavyTicks is on. */
    static void observe(Prototype p, long ns, String eventName) {
        if (!guard.on || p == null || !isTargetEvent(eventName)) return;
        try {
            Entry e = entryFor(p, eventName);
            learn(e, ns);
            if (e.heavy) {
                e.lastRunMs = wallMs.getAsLong();
                frameSpentMs += ns / 1e6;
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    /** Called from LuaPatches.onCall after LuaBudget.shouldSkip: returns true to hold this heavy handler. */
    public static boolean shouldSkip(Object fn) {
        if (!guard.on || !(fn instanceof LuaClosure c) || c.prototype == null) return false;
        if (!Threads.main()) return false;
        try {
            Event ev = LuaTiming.currentEvent();
            if (ev == null || !isTargetEvent(ev.name)) return false;
            noteFrame(FrameClock.intervalMs);
            if (!active) return false;
            Entry e = entries.get(c.prototype);
            if (e == null || !e.heavy) return false;
            if (LuaBudget.hasRule(ev, fn)) return false;   // LuaBudget rule wins when both apply
            long now = wallMs.getAsLong();
            long waited = e.lastRunMs < 0L ? -1L : Math.max(0L, now - e.lastRunMs);
            if (decideHold(true, active, false, waited, cadenceMs(e.serverFile), frameSpentMs, frameBudgetMs)) {
                e.held++;
                return true;
            }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** True when LuaSplit should dispatch {@code fn} individually on {@code eventName} so G2 can time/hold it. */
    static boolean isCandidate(String eventName, Object fn) {
        if (!guard.on || !isTargetEvent(eventName) || !(fn instanceof LuaClosure c) || c.prototype == null) return false;
        Entry e = entries.get(c.prototype);
        if (e != null) return e.eligible;
        return eligible(eventName, GameCompat.label(c.prototype), userSkip);
    }

    /** Returns and clears held count for a prototype for LuaTiming's minute top-10 report. */
    static long drainHeld(Prototype p) {
        if (p == null) return 0L;
        Entry e = entries.get(p);
        if (e == null || e.held == 0L) return 0L;
        long h = e.held;
        e.held = 0L;
        return h;
    }
}

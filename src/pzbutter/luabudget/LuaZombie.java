package pzbutter;

import java.util.Arrays;
import java.util.WeakHashMap;

/**
 * C9 luaZombieLod: handlers of OnZombieUpdate run at a rate that depends on how much the zombie matters. Tier 0 (near a live local
 * player) runs every update, tier 1 (on screen) at about 10 Hz, tier 2 (off screen) at about 4 Hz; the phases are spread over the
 * zombies and handlers, and a time budget stretches tiers 1 and 2. A handler the game or the project knows needs every frame
 * (KNOWN, luaZombieExempt) keeps full rate, and so does every handler for a zombie that has a target.
 * The decision is LuaPatches.onCall's skip, so the event dispatch, the profiler and the other Lua keys are untouched. Main thread only.
 */
public final class LuaZombie {
    private LuaZombie() {}

    public static volatile boolean on;
    static final Guard guard = new Guard("luaZombieLod", () -> on = false);
    static { FrameEnd.join(guard, now -> { if (on) frameEnd(now); }); }
    private static int near = 12;
    private static long budgetNs = 2_000_000L;
    private static final class Cfg {
        static final String[] EXEMPT = Arrays.stream(Settings.text("luaZombieExempt").split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }
    /** Mod folders whose OnZombieUpdate handlers need every update (FullBookcases' handler, all of HopOverIt_ZombieTopple). */
    static final String[] KNOWN = {"FullBookcases", "HopOverIt_ZombieTopple"};
    static final int[] BASE_TICKS = {1, 6, 15};   // 60 Hz, 10 Hz, 4 Hz
    static final int MAX_GAP_MS = 1000;

    static void init() {
        on = guard.arm();
        if (on || Settings.flag("devLuaZombieSplit")) Log.say("luaZombieLod: " + (on ? "on" : "off") + ", luaBudget " + (Settings.flag("luaBudget") ? "on" : "off") + (Settings.flag("luaZombieReadSkip") ? ", luaZombieReadSkip on" : ""));
        rsOn = on && Settings.flag("luaZombieReadSkip");
        near = 12;
        budgetNs = 2000 * 1000L;
        share = Settings.flag("luaZombieCostShare");
        reset();
    }

    // ---- pure decisions ----

    /** 0 near a live local player (whatever the screen shows), 1 on screen, 2 off screen. */
    static int tier(float distToNearestLivePlayer, boolean squareOnScreen, int near) {
        return distToNearestLivePlayer <= near ? 0 : squareOnScreen ? 1 : 2;
    }

    /**
     * The zombie's own update period in its update bucket: the bucket's frame mod, which MovingObjectUpdateSchedulerUpdateBucket.update
     * writes into GameTime.perObjectMultiplier for its whole loop (a zombie of that bucket updates on one frame in frameMod).
     */
    static int updateEvery(float perObjectMultiplier) { return Math.max(1, Math.round(perObjectMultiplier)); }

    /** A tier's period in the zombie's own updates: the frame period divided by the frames between its updates, at least 1. */
    static int updatePeriod(int framePeriod, int every) { return Math.max(1, Math.round(framePeriod / (float) every)); }

    /** The per-object multiplier a handler that runs once in q updates sees: q updates' worth. */
    static float scaled(float perObjectMultiplier, int q) { return perObjectMultiplier * q; }

    /**
     * True when a handler of this tier runs on this update. Counted in the zombie's updates (frame / every steps by exactly 1 from one
     * update to the next), not in frames: a frame-based test never fires for a zombie whose bucket updates it on frames the test skips
     * (frame mod 2 against an even period with an odd phase).
     */
    static boolean due(int tier, int phase, long frame, int[] periods, int every) {
        int q = updatePeriod(periods[tier], every);
        return q <= 1 || (frame / every + phase) % q == 0;
    }

    /** Stretch factor: this one scaled by how far the measured cost of the deferred handlers is over the budget (at least 1, at most max). */
    static double scale(double current, long costNs, long budgetNs, double max) {
        return Math.max(1.0, Math.min(max, current * costNs / Math.max(1L, budgetNs)));
    }

    /** Tier periods in frames at this frame rate: 60 Hz ticks scaled by the budget stretch, never longer than the max gap; tier 0 is never stretched. */
    static int[] periods(double scale, double fps) {
        int[] p = new int[3];
        p[0] = 1;
        int cap = (int) Math.max(1, Math.round(fps * MAX_GAP_MS / 1000.0));
        for (int t = 1; t < 3; t++) p[t] = (int) Math.max(1, Math.min(cap, Math.round(BASE_TICKS[t] * scale * fps / 60.0)));
        return p;
    }

    // ---- runtime ----

    private static long frame, frameNs, prevNs, winStartNs, deferredNs, winFrames;
    private static double fps = 60, stretch = 1;
    private static int[] periodsNow = {1, 6, 15};
    private static Thread main;
    private static boolean[] evZ = new boolean[16];
    private static int evTop;
    /** windowNs: what its deferred calls cost this window; fullNs: a frame's cost at no stretch (smoothed); periods: its own, when shared. */
    static final class H {
        int id; boolean exempt; long windowNs; double fullNs, stretch = 1; int[] periods;
        // luaZombieReadSkip: learned runs, whether every Java call so far was a read of the zombie, and the last run's outcome per zombie
        int learnedRuns, skipsSinceCheck;
        boolean readOnly, disabled;
        WeakHashMap<Object, long[]> seen;
    }
    static boolean share;
    private static final WeakHashMap<Object, H> handlers = new WeakHashMap<>();
    private static Object lastFn;
    private static H lastH;
    private static int nextId;
    // Per-zombie cache across all OnZombieUpdate handlers firing for the same zombie (eliminates N× redundant Nearness/square/tier/div lookups)
    private static Object cachedZ;
    private static long cachedFrame = -1, cachedFrameDivEvery;
    private static int cachedTier, cachedEvery, cachedZHash;
    private static int sampleCounter;
    // the call in flight: a handler we let run
    private static int depth, pendDepth;
    private static H pendH; private static long pendStart;
    // game-time compensation of the call in flight: GameTime.perObjectMultiplier before the call, NaN when not scaled, and that call's depth
    private static float pendPom = Float.NaN;
    private static int pomDepth;

    /** Fast check for LuaPatches.onCall so non-OnZombieUpdate calls pay zero LuaZombie overhead. */
    public static boolean inZombieEvent() { return on && evTop > 0 && evZ[evTop - 1]; }

    static void reset() {
        frame = 0; frameNs = prevNs = winStartNs = 0; deferredNs = 0; winFrames = 0;
        fps = 60; stretch = 1; periodsNow = periods(1, 60);
        evTop = 0; depth = 0; handlers.clear(); lastFn = null; lastH = null; cachedZ = null; cachedFrame = -1; sampleCounter = 0;
        rsH = null; rsZ = null; readSkips = readQualified = readDisabled = 0; pendH = null; nextId = 0; main = null; pendPom = Float.NaN;
    }

    public static void frameEnd(long nowNs) {
        main = Thread.currentThread();
        frame++;
        frameNs = nowNs;
        if (prevNs != 0 && nowNs > prevNs) fps = fps * 0.9 + 0.1 * (1e9 / (nowNs - prevNs));
        prevNs = nowNs;
        winFrames++;
        if (winStartNs == 0) winStartNs = nowNs;
        if (nowNs - winStartNs >= 250_000_000L) {
            long cost = deferredNs / Math.max(1, winFrames);
            stretch = scale(stretch, cost, budgetNs, MAX_GAP_MS / 100.0);
            periodsNow = periods(stretch, fps);
            if (share) share(handlers.values(), Math.max(1, winFrames), budgetNs, fps);
            deferredNs = 0; winFrames = 0; winStartNs = nowNs;
        }
    }

    /**
     * luaZombieCostShare: each handler's own stretch in place of the common one. A window's cost times the stretch it ran at estimates
     * what it would cost unstretched (both tiers together); CostShare picks the stretches that fit the budget with the smallest sum.
     */
    static void share(java.util.Collection<H> all, long frames, long budget, double fps) {
        var costly = new java.util.ArrayList<H>();
        for (H h : all) {
            if (h.windowNs > 0) {
                double full = (double) h.windowNs / frames * h.stretch;
                h.fullNs = h.fullNs == 0 ? full : (h.fullNs + full) / 2;
                h.windowNs = 0;
            }
            if (h.fullNs > 0) costly.add(h);
        }
        double[] cost = new double[costly.size()];
        for (int i = 0; i < cost.length; i++) cost[i] = costly.get(i).fullNs;
        double[] m = CostShare.solve(cost, budget, MAX_GAP_MS / 100.0);
        for (int i = 0; i < m.length; i++) {
            H h = costly.get(i);
            h.stretch = m[i];
            h.periods = periods(m[i], fps);
        }
    }

    public static void eventEnter(Object event) {
        if (evTop == evZ.length) evZ = Arrays.copyOf(evZ, evTop * 2);
        evZ[evTop++] = event instanceof zombie.Lua.Event e && "OnZombieUpdate".equals(e.name);
    }

    public static void eventExit() { if (evTop > 0) evTop--; }

    static boolean isExempt(Object fn) {
        String path;
        try { path = LuaBudget.pathOf.apply(fn); } catch (Throwable t) { return false; }
        if (path == null) return false;
        path = path.replace('\\', '/');
        for (String k : KNOWN) if (path.contains("/" + k + "/")) return true;
        for (String k : Cfg.EXEMPT) if (path.contains(k)) return true;
        return false;
    }

    private static long snap(zombie.characters.IsoZombie z) {
        return Float.floatToIntBits(z.getX()) * 31L + Float.floatToIntBits(z.getY()) + (long) Float.floatToIntBits(z.getHealth()) * 17L
            + (long) z.getDir().ordinal() * 7919L + (z.getTarget() == null ? 0 : 1);
    }

    private static float nearestPlayer(zombie.characters.IsoZombie z) {
        return Nearness.dist(z, true);
    }

    private static H handlerOf(Object fn) {
        if (fn == lastFn) return lastH;
        H h = handlers.get(fn);
        if (h == null) { h = new H(); h.id = nextId++; h.exempt = isExempt(fn); handlers.put(fn, h); }
        lastFn = fn; lastH = h;
        return h;
    }

    // TODO: Variant rounds (V-004)
    /** The rate throttle (luaZombieLod): true skips this handler call. */
    static boolean throttle(Object fn, Object[] args) {
        if (!on || evTop == 0 || !evZ[evTop - 1] || args == null || args.length != 1 || !(args[0] instanceof zombie.characters.IsoZombie z) || Thread.currentThread() != main) return false;
        return throttleHot(fn, z, null);
    }

    private static boolean throttleHot(Object fn, zombie.characters.IsoZombie z, H knownH) {
        if (scaling()) return false;   // triggered by a stretched handler: runs as often as that one, on its step
        int t, every, zHash;
        long frameDiv;
        if (z == cachedZ && frame == cachedFrame) {
            t = cachedTier; every = cachedEvery; zHash = cachedZHash; frameDiv = cachedFrameDivEvery;
        } else {
            // Active/attacking zombies stay full rate (per-zombie hotness instead of disabling entire handler globally)
            if (z.getTarget() != null) {
                t = 0; every = 1; zHash = 0; frameDiv = frame;
            } else {
                float d2 = Nearness.distSq(z, true, zombie.characters.IsoPlayer.numPlayers);
                float nearSq = (float) near * near;
                if (d2 <= nearSq) {
                    t = 0; every = 1; zHash = 0; frameDiv = frame;
                } else {
                    zombie.iso.IsoGridSquare sq = z.getCurrentSquare();
                    t = (sq != null && sq.IsOnScreen()) ? 1 : 2;
                    zombie.GameTime gt = zombie.GameTime.instance;
                    every = gt == null ? 1 : updateEvery(gt.perObjectMultiplier);
                    frameDiv = every == 1 ? frame : frame / every;
                    zHash = System.identityHashCode(z) * 31;
                }
            }
            cachedZ = z; cachedFrame = frame; cachedTier = t; cachedEvery = every; cachedZHash = zHash; cachedFrameDivEvery = frameDiv;
        }
        if (t == 0) return false;
        H h = knownH != null ? knownH : handlerOf(fn);
        if (h.exempt) return false;
        int[] periods = share && h.periods != null ? h.periods : periodsNow;
        int q = updatePeriod(periods[t], every);
        if (q <= 1) return false;
        int phase = (zHash + h.id * 7) & 0x7fffffff;
        if ((frameDiv + phase) % q != 0) return true;
        // Sample nanoTime 1 call in 16 to avoid per-call clock overhead while tracking handler cost accurately
        if ((++sampleCounter & 15) == 0) { pendH = h; pendDepth = depth; pendStart = System.nanoTime(); }
        zombie.GameTime gt = zombie.GameTime.instance;
        if (gt != null) stretchCall(gt, q);
        return false;
    }

    /** The call at the current depth sees q updates of game time until its own exit. */
    static void stretchCall(zombie.GameTime gt, int q) { pomDepth = depth; pendPom = gt.perObjectMultiplier; gt.perObjectMultiplier = scaled(pendPom, q); }

    // ---- luaZombieReadSkip (Plan 34 L-DIRTY Beat): skip a handler call whose inputs did not change ----
    //
    // A handler qualifies after LEARN_RUNS runs in which every Java call it made was an allow-listed read of its own zombie (any other
    // call disqualifies it for good). A call is then skipped when the zombie's last run of that handler had no effect (no off-list Java
    // call, no table write anywhere, the zombie unchanged) and the zombie's fingerprint is what that run left. Every CHECK_EVERY-th skip
    // runs anyway; a run with an effect there stops the handler qualifying. What a handler reads from Lua globals is not seen: the sampled
    // check is what catches those.

    static boolean rsOn;
    static final int LEARN_RUNS = 32, CHECK_EVERY = 64;
    static long tableWrites, readSkips, readQualified, readDisabled;
    /** Methods a qualifying handler may call, on its own zombie only. */
    static final java.util.Set<String> READS = java.util.Set.of("getX", "getY", "getZ", "getCurrentSquare", "getSquare", "getHealth", "isDead",
        "getTarget", "getModData", "getCurrentState");

    // the handler run being watched (main thread)
    private static H rsH; private static Object rsZ;
    private static int rsDepth; private static long rsW0, rsSnap0, rsFp0;
    private static boolean rsOff, rsLearning, rsChecking, rsCheckNext;

    /** Called by the table-write rewrite before every write path of a Lua table. */
    public static void wrote() { tableWrites++; }

    /** True while a handler run is watched: the Java-call hook asks this before it builds the method name. */
    public static boolean watching() { return rsH != null; }

    /** Kahlua to Java call while a handler runs: anything but an allow-listed read of the handler's own zombie is an outside effect. */
    public static void javaCall(Object receiver, String method) {
        H h = rsH;
        if (h == null) return;
        if (receiver == rsZ && READS.contains(method)) return;
        rsOff = true;
        if (rsLearning) h.disabled = true;
    }

    /** True when this call can be skipped: the handler is read-only, z's last run of it changed nothing and fp is what it left. */
    static boolean readSkip(H h, Object z, long fp) {
        if (!h.readOnly || h.disabled || h.seen == null) return false;
        long[] st = h.seen.get(z);
        if (st == null || st[1] == 0 || st[0] != fp) return false;
        if (++h.skipsSinceCheck >= CHECK_EVERY) { h.skipsSinceCheck = 0; rsCheckNext = true; return false; }
        readSkips++;
        return true;
    }

    /** The handler call that was let run starts: what it will be judged against. */
    static void runBegin(H h, Object z, long fp, long snap) {
        rsH = h; rsZ = z; rsDepth = depth; rsW0 = tableWrites; rsSnap0 = snap; rsFp0 = fp; rsOff = false;
        rsLearning = !h.disabled && !h.readOnly && h.learnedRuns < LEARN_RUNS;
        rsChecking = rsCheckNext;
        rsCheckNext = false;
    }

    /** The watched run ended: effect or none, what it left, and the learning and sampling rules. */
    static void runEnd(long fpAfter, long snapAfter) {
        H h = rsH; Object z = rsZ;
        rsH = null; rsZ = null;
        boolean effect = rsOff || tableWrites != rsW0 || snapAfter != rsSnap0 || fpAfter != rsFp0;
        if (rsLearning) {
            if (++h.learnedRuns >= LEARN_RUNS && !h.disabled) { h.readOnly = true; readQualified++; }
        } else if (rsChecking && effect && h.readOnly) {
            h.readOnly = false; h.disabled = true; readDisabled++;
            Log.say("luaZombieReadSkip: handler " + h.id + " stopped qualifying (a sampled run had an effect)");
        }
        if (h.seen == null) h.seen = new WeakHashMap<>();
        long[] st = h.seen.get(z);
        if (st == null) h.seen.put(z, st = new long[2]);
        st[0] = fpAfter;
        st[1] = effect ? 0 : 1;
    }

    /** What the handler's reads depend on, as one number: the zombie's square, state and target, its health, and its mod-data table's writes. */
    static long fingerprint(zombie.characters.IsoZombie z) {
        long h = System.identityHashCode(z.getCurrentSquare());
        h = h * 31 + System.identityHashCode(z.getCurrentState());
        h = h * 31 + System.identityHashCode(z.getTarget());
        h = h * 31 + Float.floatToIntBits(z.getHealth());
        int w = UiWrites.snapshot(z.getModData());
        return h * 31 + (w >= 0 ? w : tableWrites);   // no per-table count: any write anywhere moves it (fewer skips, never a wrong one)
    }

    /** At world exit: the applied line, once the key was on. */
    static void reportReadSkip() {
        if (rsOn) Log.say(readSkipStatus());
    }

    static String readSkipStatus() {
        return "luaZombieReadSkip: " + readQualified + " handlers qualify, " + readSkips + " skips, " + readDisabled + " disabled";
    }

    // TODO: Variant rounds (V-029)
    /** LuaCaller.protectedCallVoid entry: true skips this handler call. */
    public static boolean skip(Object fn, Object[] args) {
        if (!on || evTop == 0 || !evZ[evTop - 1] || args == null || args.length != 1 || !(args[0] instanceof zombie.characters.IsoZombie z) || Thread.currentThread() != main)
            return false;
        if (!rsOn) return throttleHot(fn, z, null);
        H h = handlerOf(fn);
        if (h.exempt || h.disabled) return throttleHot(fn, z, h);
        long fp = fingerprint(z);
        if (readSkip(h, z, fp)) return true;
        boolean t = throttleHot(fn, z, h);
        if (!t) runBegin(h, z, fp, snap(z));
        return t;
    }

    public static void callEnter() { depth++; }

    /**
     * True inside a counted handler call. Entry counts a call of OnZombieUpdate and every call inside one, whatever its event; so an exit
     * belongs to a counted call exactly when this is true, also when the key went off in between.
     */
    public static boolean inCall() { return depth > 0; }

    /** Test seam: a handler call in flight at the current depth. */
    static void markPending() { pendH = new H(); pendDepth = depth; pendStart = System.nanoTime(); }

    static boolean pending() { return pendH != null; }

    /** True while a handler call runs with a scaled GameTime.perObjectMultiplier. */
    static boolean scaling() { return !Float.isNaN(pendPom); }

    /** LuaCaller.protectedCallVoid exit of a counted call: the call we let run gets its time step back and is measured. */
    public static void callExit() {
        int d = depth > 0 ? depth-- : 0;
        if (rsH != null && d == rsDepth) {
            try { runEnd(rsZ instanceof zombie.characters.IsoZombie z ? fingerprint(z) : rsFp0, rsZ instanceof zombie.characters.IsoZombie z2 ? snap(z2) : rsSnap0); }
            catch (Throwable t) { rsOn = false; rsH = null; rsZ = null; }
        }
        if (!Float.isNaN(pendPom) && d == pomDepth) {
            zombie.GameTime gt = zombie.GameTime.instance;
            if (gt != null) gt.perObjectMultiplier = pendPom;
            pendPom = Float.NaN;
        }
        H h = pendH;
        if (h == null || d != pendDepth) return;   // a nested Lua call inside the handler is not the handler's end
        pendH = null;
        long ran = (System.nanoTime() - pendStart) << 4;   // 1-in-16 sampled
        deferredNs += ran;
        h.windowNs += ran;
    }
}

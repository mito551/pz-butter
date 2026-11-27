package pzbutter;

import java.util.Arrays;
import java.util.WeakHashMap;

/**
 * C9 luaZombieLod: handlers of OnZombieUpdate run at a rate that depends on how much the zombie matters. Tier 0 (near a live local
 * player) runs every update, tier 1 (on screen) at about 10 Hz, tier 2 (off screen) at about 4 Hz; the phases are spread over the
 * zombies and handlers, and a time budget stretches tiers 1 and 2. A handler the game or the project knows needs every frame
 * (KNOWN, luaZombieExempt) and a handler seen changing a zombie (luaZombieWriters=learn) for luaZombieHotMs keep full rate.
 * The decision is LuaPatches.onCall's skip, so the event dispatch, the profiler and the other Lua keys are untouched. Main thread only.
 */
public final class LuaZombie {
    private LuaZombie() {}

    public static volatile boolean on;
    private static int near = 12;
    private static long budgetNs = 2_000_000L, hotNs = 1_000_000_000L;
    private static boolean learn = true;
    private static String[] exempt = new String[0];
    /** Mod folders whose OnZombieUpdate handlers need every update (FullBookcases' handler, all of HopOverIt_ZombieTopple). */
    static final String[] KNOWN = {"FullBookcases", "HopOverIt_ZombieTopple"};
    static final int[] BASE_TICKS = {1, 6, 15};   // 60 Hz, 10 Hz, 4 Hz
    static final int MAX_GAP_MS = 1000;

    static void init() {
        on = Settings.flag("luaZombieLod");
        near = Settings.num("luaZombieNear", 12, 1, 100);
        budgetNs = Settings.num("luaZombieBudgetUs", 2000, 100, 100_000) * 1000L;
        hotNs = Settings.num("luaZombieHotMs", 1000, 0, 60_000) * 1_000_000L;
        share = Settings.flag("luaZombieCostShare");
        learn = !"off".equalsIgnoreCase(Settings.text("luaZombieWriters", "learn"));
        exempt = Arrays.stream(Settings.text("luaZombieExempt", "").split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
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
    static final class H { int id; boolean exempt; long hotUntilNs; long windowNs; double fullNs, stretch = 1; int[] periods; }
    static boolean share;
    private static final WeakHashMap<Object, H> handlers = new WeakHashMap<>();
    private static int nextId;
    // the call in flight: a handler we let run
    private static int depth, pendDepth;
    private static H pendH; private static Object pendZ; private static long pendStart; private static int pendTier; private static long pendSnap;
    // game-time compensation of the call in flight: GameTime.perObjectMultiplier before the call, NaN when not scaled
    private static float pendPom = Float.NaN;

    static void reset() {
        frame = 0; frameNs = prevNs = winStartNs = 0; deferredNs = 0; winFrames = 0;
        fps = 60; stretch = 1; periodsNow = periods(1, 60);
        evTop = 0; depth = 0; handlers.clear(); pendH = null; pendZ = null; nextId = 0; main = null; pendPom = Float.NaN;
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
        for (String k : exempt) if (path.contains(k)) return true;
        return false;
    }

    private static long snap(zombie.characters.IsoZombie z) {
        return Float.floatToIntBits(z.getX()) * 31L + Float.floatToIntBits(z.getY()) + (long) Float.floatToIntBits(z.getHealth()) * 17L
            + (long) z.getDir().ordinal() * 7919L + (z.getTarget() == null ? 0 : 1);
    }

    private static float nearestPlayer(zombie.characters.IsoZombie z) {
        float best = Float.MAX_VALUE;
        for (int i = 0; i < zombie.characters.IsoPlayer.numPlayers; i++) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[i];
            if (p == null || p.isDead()) continue;
            float dx = p.getX() - z.getX(), dy = p.getY() - z.getY();
            best = Math.min(best, (float) Math.sqrt(dx * dx + dy * dy));
        }
        return best;
    }

    /** LuaCaller.protectedCallVoid entry: true skips this handler call. */
    public static boolean skip(Object fn, Object[] args) {
        if (!on || evTop == 0 || !evZ[evTop - 1] || args == null || args.length != 1 || !(args[0] instanceof zombie.characters.IsoZombie z) || Thread.currentThread() != main) return false;
        H h = handlers.get(fn);
        if (h == null) { h = new H(); h.id = nextId++; h.exempt = isExempt(fn); handlers.put(fn, h); }
        if (h.exempt || (learn && h.hotUntilNs > frameNs)) return false;
        float d = nearestPlayer(z);
        zombie.iso.IsoGridSquare sq = d <= near ? null : z.getCurrentSquare();
        int t = tier(d, sq != null && sq.IsOnScreen(), near);
        if (t == 0) { return false; }
        int phase = (System.identityHashCode(z) * 31 + h.id * 7) & 0x7fffffff;
        zombie.GameTime gt = zombie.GameTime.instance;
        int every = gt == null ? 1 : updateEvery(gt.perObjectMultiplier);
        int[] periods = share && h.periods != null ? h.periods : periodsNow;
        int q = updatePeriod(periods[t], every);
        if (!due(t, phase % q, frame, periods, every)) return true;
        pendH = h; pendDepth = depth; pendZ = z; pendStart = System.nanoTime(); pendTier = t; pendSnap = learn ? snap(z) : 0;
        // The handler now runs once in q of the zombie's updates: it sees q updates' worth of game time, as stock's q calls would add up.
        // ponytail: the first call after a hot or exempt spell is scaled by q too, one over-long step per transition.
        if (gt != null && q > 1) { pendPom = gt.perObjectMultiplier; gt.perObjectMultiplier = scaled(pendPom, q); }
        return false;
    }

    /** LuaCaller.protectedCallVoid exit: the call we let run is measured, and a handler that changed the zombie is hot. */
    public static void callEnter() { depth++; }

    /** Test seam: a handler call in flight at the current depth. */
    static void markPending() { pendH = new H(); pendDepth = depth; pendStart = System.nanoTime(); }

    static boolean pending() { return pendH != null; }

    /** True while a handler call runs with a scaled GameTime.perObjectMultiplier: its exit must restore it even if the key went off. */
    public static boolean scaling() { return !Float.isNaN(pendPom); }

    public static void callExit() {
        int d = depth > 0 ? depth-- : 0;
        H h = pendH;
        if (h == null || d != pendDepth) return;   // a nested Lua call inside the handler is not the handler's end
        pendH = null;
        if (!Float.isNaN(pendPom)) { zombie.GameTime gt = zombie.GameTime.instance; if (gt != null) gt.perObjectMultiplier = pendPom; pendPom = Float.NaN; }
        long ran = System.nanoTime() - pendStart;
        deferredNs += ran;
        h.windowNs += ran;
        if (learn && pendZ instanceof zombie.characters.IsoZombie z && snap(z) != pendSnap) h.hotUntilNs = frameNs + hotNs;
        pendZ = null;
    }
}

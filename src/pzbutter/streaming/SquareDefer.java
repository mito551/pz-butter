package pzbutter;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * SquareDefer: other mods' LoadGridsquare and LoadChunk handlers run a little later, nearest chunk first, under a
 * per-frame budget, so a fast drive does not turn every freshly loaded chunk into one long tick.
 */
public final class SquareDefer {
    public static final Guard guard = new Guard("squareDefer", SquareDefer::onTrip);

    static final int ARRIVAL_GATE = 256, PICK_N = 16, CLOCK_EVERY = 8, SWEEP_SLICE = 64;
    static final double HEADING_BONUS = 4000, EXIT_FLUSH_TILES = 24, MAX_TICK_BUDGET_MS = 16;
    static final long DISCONTINUITY_NS = 5_000_000_000L, SWEEP_WINDOW_NS = 10_000_000_000L;
    static final long STALL_NS = 33_000_000L, FREEZE_NS = 300_000_000L;
    static final long UNLIMITED = Long.MAX_VALUE;
    static final double NS_PER_ITEM = 50_000, JUMP_TILES = 8;   // the first guess for an item's cost; a longer move in one tick is a teleport

    /** The engine, behind a seam so the gate logic can be tested without it. */
    static abstract class World {
        abstract boolean ownerThread();
        abstract Object chunkOf(Object square);
        abstract int sx(Object square);
        abstract int sy(Object square);
        abstract boolean hasGenerator(Object square);
        abstract int cwx(Object chunk);
        abstract int cwy(Object chunk);
        /** The chunk the cell holds for that chunk's grid square; null when it has unloaded. */
        abstract Object loadedChunk(int wx, int wy);
        /** Made in this session, not read from the save: its load events will not fire a second time as new. */
        abstract boolean newChunk(Object chunk);
        abstract boolean hasPlayer();
        abstract double px();
        abstract double py();
        abstract boolean inVehicle();
        abstract boolean paused();
        /** A dedicated or hosting server process: it sends chunks to players. */
        boolean server() { return false; }
        /** The game's frame cap, or 0 on a server or when the frame rate is uncapped. */
        abstract int gameFpsCap();
        abstract void dispatch(String event, Object item);
    }

    static World world;
    static BooleanSupplier lmdActive = () -> false;
    static LongSupplier clock = System::nanoTime;

    // config, written by Task 4's init/rearm from Settings
    static boolean deferOnFoot = true, blockedByLmd, timing;
    static double maxBudgetMs = 4;
    static int minFpsSetting = 0;

    static SquareQueue q = new SquareQueue();
    static SquareScheduler sched = new SquareScheduler();
    static Object dispatching, lastChunk;
    static SquareQueue.Bucket lastBucket;
    static boolean inGame, smoothing, deferring, onArrival, tripped, lmdLogged;

    // counters for the minute line
    static long arrivals, arrived, deferred, ran, moved, stale, dropped, maxDepth;
    static double lastDrainMs, longestDrainNs, budgetSumMs;
    static long ticks, stalls, stallsWithArrivals, freezes;
    static double lastTick, lastPx, lastPy, headingX, headingY;
    static long windowStart, sweepLeft;
    static double tilesPerSec, nsPerItem = NS_PER_ITEM;   // smoothed: how fast the player moves, what one queued item costs

    private static long[] cand = new long[PICK_N];
    private static final SquareQueue.Dead DEAD = (wx, wy) -> world == null || world.loadedChunk(wx, wy) == null;

    private SquareDefer() {}

    /** True = skip the original handler. */
    public static boolean onEvent(String event, Object arg) {
        if (!guard.on || world == null) return passthrough(event);
        switch (event) {
            case "LoadGridsquare": return onSquare(arg);
            case "LoadChunk": return onChunk(arg);
            case "OnTick":
                try { onTick(); } catch (Throwable t) { guard.fail(t); }
                return false;
            default: return false;
        }
    }

    /** The world-level events: the drain on entry, the reset on the main menu. */
    @Guarded("guard")
    public static void onEvent1(String event) {
        if ("OnGameStart".equals(event) || "OnServerStarted".equals(event)) enterWorld();
        else if ("OnMainMenuEnter".equals(event)) { rearm(); mainMenu(); }
        else if ("OnSave".equals(event) && q.depth > 0 && world != null && world.ownerThread()) runNew();   // fires before the game writes the world
    }

    /**
     * A chunk is about to leave the map. What waits for a chunk read from the save is dropped as before: the game fires its events
     * again at the next load. A new chunk comes back as an old one, so a handler that acts on new chunks only runs now or never.
     */
    @Guarded("guard")
    public static void leaving(Object chunk) {
        if (!guard.on || q.depth == 0 || world == null || !world.ownerThread() || !world.newChunk(chunk)) return;
        runNow(q.get(SquareQueue.key(world.cwx(chunk), world.cwy(chunk))), chunk);
    }

    /**
     * The server writes a chunk, for a player who downloads it or for the disk. In the unmodified game every handler has run by then, so
     * an object a mod places on a fresh square is part of what the player gets; what still waits for this chunk runs first (C-465).
     */
    @Guarded("guard")
    public static void written(Object chunk) {
        if (!guard.on || q.depth == 0 || world == null || !world.server() || !world.ownerThread()) return;
        runNow(q.get(SquareQueue.key(world.cwx(chunk), world.cwy(chunk))), chunk);
    }

    /** Runs what waits for new chunks; returns how many items ran. */
    static int runNew() {
        int n = 0;
        for (int i = q.n - 1; i >= 0; i--) {
            if (i >= q.n) continue;   // a handler emptied other buckets
            SquareQueue.Bucket b = q.liveAt(i);
            Object live = world.loadedChunk(b.wx, b.wy);
            if (live != null && world.newChunk(live)) n += runNow(b, live);
        }
        return n;
    }

    /** One bucket without a budget; squares its handlers load meanwhile run inline, as in flushAll. */
    private static int runNow(SquareQueue.Bucket b, Object live) {
        if (b == null) return 0;
        boolean was = deferring;
        deferring = false;
        try { return drainBucket(b, live, true, 0); } finally { deferring = was; }
    }

    /** While the gate is off, a queue left behind still has to run: one draining tick and it is gone. */
    private static boolean passthrough(String event) {
        if (q.depth > 0 && "OnTick".equals(event) && world != null && world.ownerThread()) flushAll();
        return false;
    }

    private static void flushAll() {
        // squares a handler loads during an unlimited pass run inline: queued, they would join the same pass, which has
        // no per-pass chunk check, and a handler chain could keep it going forever
        boolean was = deferring;
        deferring = false;
        try { drain(UNLIMITED); } catch (Throwable t) { guard.fail(t); }
        finally { deferring = was; }
        q.clear();
    }

    private static boolean onSquare(Object square) {
        // the owner thread first: another thread's arrival must not touch the counters onTick zeroes, and the replay
        // would otherwise count the same square twice
        if (!world.ownerThread()) return false;
        arrivals++;
        arrived++;
        Object chunk = world.chunkOf(square);
        if (!deferring || square == dispatching || world.hasGenerator(square)) return false;
        SquareQueue.Bucket b;
        if (chunk == lastChunk && lastBucket != null && q.pushTo(lastBucket, square)) {
            b = lastBucket;
        } else {
            b = q.bucketAt(Math.floorDiv(world.sx(square), 8), Math.floorDiv(world.sy(square), 8));
            if (!q.pushTo(b, square)) return false;
            lastChunk = chunk;
            lastBucket = b;
        }
        deferred++;
        if (q.depth > maxDepth) maxDepth = q.depth;
        return true;
    }

    private static boolean onChunk(Object chunk) {
        if (!deferring || !world.ownerThread() || chunk == dispatching) return false;
        q.pushTail(chunk, world.cwx(chunk), world.cwy(chunk));
        deferred++;
        if (q.depth > maxDepth) maxDepth = q.depth;
        return true;
    }

    private static void onTick() {
        long now = clock.getAsLong();
        lastChunk = null;   // chunk objects are pooled: a cached bucket is only good within one frame
        double frameMs = Double.NaN;
        double gap = lastTick == 0 ? -1 : (now - lastTick) / 1e6;
        if (gap >= 0 && gap * 1e6 < DISCONTINUITY_NS) {
            frameMs = gap;
            sched.observe(frameMs - lastDrainMs);
            if (inGame) {
                if (frameMs * 1e6 >= STALL_NS) stash();
                if (frameMs * 1e6 >= FREEZE_NS) freezes++;
            }
        }
        lastTick = now;

        boolean hasPlayer = world.hasPlayer();
        double px = 0, py = 0, hx = 0, hy = 0;
        if (hasPlayer) {
            px = world.px();
            py = world.py();
            double dx = px - lastPx, dy = py - lastPy;
            double len = Math.sqrt(dx * dx + dy * dy);
            if (gap >= 0 && len >= 0.1) { hx = dx / len; hy = dy / len; }
            if (gap > 0 && len <= JUMP_TILES) tilesPerSec += (len * 1000 / gap - tilesPerSec) / 8;
            lastPx = px;
            lastPy = py;
        }
        headingX = hx;
        headingY = hy;

        boolean vehicle = world.inVehicle();
        boolean was = onArrival;
        // On foot with deferral off for foot traffic, the squares run as they arrive: the player is not moving fast
        // enough for them to bunch up, and the walk is where a mod expects its handler to have run already.
        onArrival = smoothing && inGame && !deferOnFoot && hasPlayer && !vehicle;
        boolean flushNear = onArrival && !was && q.depth > 0;
        boolean flushing = !smoothing && inGame && q.depth > 0;
        boolean drainMode = smoothing && !onArrival;
        deferring = drainMode;

        int minFps = minFpsSetting > 0 ? minFpsSetting : world.gameFpsCap();
        double budget = sched.budget(world.paused(), inGame, frameMs, (int) Math.min(arrivals, Integer.MAX_VALUE),
                minFps, maxBudgetMs, ARRIVAL_GATE);
        if (inGame && !world.paused() && !Double.isNaN(frameMs) && arrivals < ARRIVAL_GATE)
            budget = Math.max(budget, SquareScheduler.floorMs(q.depth, nsPerItem, frameMs, tilesPerSec));
        budget = Math.min(budget, MAX_TICK_BUDGET_MS);
        budgetSumMs += budget;
        ticks++;
        arrivals = 0;
        lastDrainMs = 0;

        if (flushNear || flushing || (drainMode && budget > 0 && q.depth > 0)) {
            long before = clock.getAsLong(), ranBefore = ran;
            if (flushNear) flushNear(px, py);
            if (flushing || (drainMode && budget > 0 && q.depth > 0)) drain((long) (budget * 1e6));
            // the exit flush is work this frame did too, so it is charged to the drain and not to the native frame;
            // a drain this long also shows up as a stall in the next frame's gap, so it is not counted twice here
            lastDrainMs = (clock.getAsLong() - before) / 1e6;
            if (lastDrainMs * 1e6 > longestDrainNs) longestDrainNs = lastDrainMs * 1e6;
            if (ran > ranBefore) nsPerItem += (lastDrainMs * 1e6 / (ran - ranBefore) - nsPerItem) / 8;
        }

        if (inGame) {
            if (now - windowStart >= SWEEP_WINDOW_NS) {
                windowStart = now;
                sweepLeft = q.n;
            }
            if (sweepLeft > 0) {
                dropped += q.sweepStep(DEAD, (int) Math.min(sweepLeft, q.n), SWEEP_SLICE);
                sweepLeft = q.sweepNext;
            }
        }
        if (timing) maybeReport(now);
    }

    /** The last minute line, kept for the test. */
    static String lastReport;
    private static final Window minute = new Window(60_000_000_000L);

    /** Once a minute, the counters of the window just gone, then zero them. */
    private static void maybeReport(long now) {
        if (minute.due(now) < 0) return;
        String line = "squareDefer: last 60s: arrived " + arrived + ", deferred " + deferred + ", ran " + ran
            + ", moved " + moved + ", stale " + stale + ", dropped " + dropped
            + ", depth " + q.depth + " (max " + maxDepth + "), longest drain " + Fmt.f1(longestDrainNs / 1e6) + " ms"
            + ", avg budget " + Fmt.f1(ticks == 0 ? 0 : budgetSumMs / ticks) + " ms"
            + ", stalls " + stalls + " (with arrivals " + stallsWithArrivals + "), freezes " + freezes;
        lastReport = line;
        Log.say(line);
        arrived = deferred = ran = moved = stale = dropped = 0;
        maxDepth = 0;
        longestDrainNs = budgetSumMs = 0;
        ticks = stalls = stallsWithArrivals = freezes = 0;
    }

    private static void stash() { stalls++; if (arrivals > 0) stallsWithArrivals++; }

    /** Drains every bucket whose chunk centre is within the exit-flush radius of the player, with no budget. */
    private static void flushNear(double px, double py) {
        if (near.length < Math.max(1, q.n)) near = new long[Math.max(16, q.n * 2)];
        int n = q.nearKeys(px, py, EXIT_FLUSH_TILES, near);
        for (int i = 0; i < n; i++) {
            SquareQueue.Bucket b = q.get(near[i]);
            if (b == null) continue;
            Object live = world.loadedChunk(b.wx, b.wy);
            if (live == null) { dropped += q.dropBucket(near[i]); continue; }
            drainBucket(b, live, true, 0);
        }
    }

    private static long[] near = new long[16], done = new long[PICK_N];
    private static int doneN;

    /**
     * Pops and dispatches this bucket's live items, stopping on a spent budget. A square whose chunk changed object
     * was recycled into a chunk that has already loaded, and a tail whose chunk is gone is stale: neither runs.
     */
    private static int drainBucket(SquareQueue.Bucket b, Object live, boolean unlimited, long end) {
        int n = 0, since = 0;
        while (true) {
            Object item = q.popFrom(b);
            if (item == null) return n;
            boolean tail = q.lastPopTail;
            if (tail ? item != live : world.chunkOf(item) != live) {
                if (tail) stale++; else moved++;
                continue;
            }
            dispatching = item;
            try { world.dispatch(tail ? "LoadChunk" : "LoadGridsquare", item); }
            finally { dispatching = null; }
            n++;
            ran++;
            if (!unlimited && ++since >= CLOCK_EVERY) {
                since = 0;
                if (clock.getAsLong() >= end) return n;
            }
        }
    }

    /** One draining pass: up to PICK_N nearest chunks at a time, stopping when the budget is spent. */
    static int drain(long budgetNs) {
        if (q.depth == 0 || world == null) return 0;
        boolean unlimited = budgetNs == UNLIMITED;
        long end = unlimited ? Long.MAX_VALUE : clock.getAsLong() + budgetNs;
        boolean hasPlayer = world.hasPlayer();
        double px = hasPlayer ? world.px() : 0, py = hasPlayer ? world.py() : 0;
        int nc = 0, ci = 0, dispatched = 0;
        doneN = 0;
        while (q.depth > 0) {
            if (!unlimited && (clock.getAsLong() >= end || dispatched > 0 && !FrameBudget.take(FrameBudget.Lane.LUA_LOAD, 0))) break;
            if (ci >= nc) {
                if (hasPlayer) {
                    nc = q.pickN(px, py, headingX, headingY, HEADING_BONUS, cand, PICK_N);
                } else {
                    long k = q.anyKey();
                    nc = k == SquareQueue.NONE ? 0 : 1;
                    if (nc == 1) cand[0] = k;
                }
                if (nc == 0) break;
                // a handler may load squares of a chunk this pass has already drained: those wait for the next frame,
                // so one frame's work stays bounded and a chain of handlers cannot feed itself forever
                if (!unlimited) {
                    int kept = 0;
                    for (int i = 0; i < nc; i++) if (!seen(cand[i])) cand[kept++] = cand[i];
                    nc = kept;
                }
                ci = 0;
                if (nc == 0) break;
            }
            long key = cand[ci++];
            SquareQueue.Bucket b = q.get(key);
            if (b == null) continue;
            Object live = world.loadedChunk(b.wx, b.wy);
            if (live == null) { dropped += q.dropBucket(key); continue; }
            dispatched += drainBucket(b, live, unlimited, end);
            if (!unlimited && clock.getAsLong() >= end) break;
        }
        return dispatched;
    }

    /** True when this pass already drained that chunk; records it otherwise. */
    private static boolean seen(long key) {
        for (int i = 0; i < doneN; i++) if (done[i] == key) return true;
        if (doneN == done.length) done = java.util.Arrays.copyOf(done, doneN * 2);
        done[doneN++] = key;
        return false;
    }

    /** The world has just loaded: everything queued during the load runs now, where there is no frame to spoil. */
    private static void enterWorld() {
        blockedByLmd = lmdActive.getAsBoolean();
        long before = clock.getAsLong();
        int n = q.depth;
        if (blockedByLmd) {
            q.clear();
            if (guard.on && !lmdLogged) { lmdLogged = true; Log.say("squareDefer off: Let Me Drive! is on and already does this"); }
        } else {
            flushAll();
        }
        // inGame and the resets below happen either way: onTick recomputes `deferring` from `smoothing`, so a blocked
        // world that left smoothing set would quietly start deferring again on the first tick.
        inGame = true;
        smoothing = guard.on && !blockedByLmd;
        deferring = smoothing;
        onArrival = false;
        lastTick = 0;
        arrivals = 0;
        lastPx = lastPy = 0;
        headingX = headingY = 0;
        windowStart = 0;
        sweepLeft = 0;
        if (!blockedByLmd) Log.say("squareDefer: starting area " + n + " squares in " + Fmt.f1((clock.getAsLong() - before) / 1e6) + " ms");
    }

    static void mainMenu() {
        q.clear();
        q = new SquareQueue();
        sched = new SquareScheduler();
        inGame = false;
        onArrival = tripped = lmdLogged = false;
        dispatching = lastChunk = null;
        lastBucket = null;
        arrivals = arrived = deferred = ran = moved = stale = dropped = 0;
        maxDepth = 0;
        lastDrainMs = longestDrainNs = budgetSumMs = 0;
        ticks = stalls = stallsWithArrivals = freezes = 0;
        lastTick = lastPx = lastPy = headingX = headingY = 0;
        windowStart = sweepLeft = 0;
        tilesPerSec = 0;
        nsPerItem = NS_PER_ITEM;
        minute.reset();
        lastReport = null;
        guard.rearm();
    }

    private static void onTrip() { tripped = true; }

    /** Reads the settings and arms the gate; init calls this from the Features row, and a main menu again. */
    static void rearm() {
        maxBudgetMs = 4;
        minFpsSetting = 0;
        deferOnFoot = Settings.flag("squareDeferOnFoot");
        timing = Settings.flag("squareDeferTiming");
        guard.arm();
        smoothing = guard.on && !blockedByLmd;
        deferring = smoothing;   // armed before a world is entered, so the load's burst queues and enterWorld drains it
    }

    /** The engine, behind the World seam. */
    static final class GameWorld extends World {
        @Override boolean ownerThread() {
            se.krka.kahlua.vm.KahluaThread t = zombie.Lua.LuaManager.thread;
            return t == null || t.debugOwnerThread == null || t.debugOwnerThread == Thread.currentThread();
        }
        @Override Object chunkOf(Object square) { return ((zombie.iso.IsoGridSquare) square).getChunk(); }
        @Override int sx(Object square) { return ((zombie.iso.IsoGridSquare) square).getX(); }
        @Override int sy(Object square) { return ((zombie.iso.IsoGridSquare) square).getY(); }
        @Override boolean hasGenerator(Object square) { return ((zombie.iso.IsoGridSquare) square).getGenerator() != null; }
        @Override int cwx(Object chunk) { return ((zombie.iso.IsoChunk) chunk).wx; }
        @Override int cwy(Object chunk) { return ((zombie.iso.IsoChunk) chunk).wy; }
        @Override Object loadedChunk(int wx, int wy) {
            zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
            zombie.iso.IsoCell c = w == null ? null : w.getCell();
            return c == null ? null : c.getChunkForGridSquare(wx * 8, wy * 8, 0);
        }
        @Override boolean newChunk(Object chunk) { return ((zombie.iso.IsoChunk) chunk).isNewChunk(); }
        @Override boolean hasPlayer() {
            return !zombie.network.GameServer.server && zombie.characters.IsoPlayer.players[0] != null;
        }
        @Override double px() { return zombie.characters.IsoPlayer.players[0].getX(); }
        @Override double py() { return zombie.characters.IsoPlayer.players[0].getY(); }
        @Override boolean inVehicle() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
            return p != null && p.getVehicle() != null;
        }
        @Override boolean paused() { return zombie.GameTime.isGamePaused(); }
        @Override boolean server() { return zombie.network.GameServer.server; }
        @Override int gameFpsCap() {
            if (zombie.network.GameServer.server) return 0;
            zombie.core.PerformanceSettings s = zombie.core.PerformanceSettings.instance;
            return s == null || s.isFramerateUncapped() ? 0 : zombie.core.PerformanceSettings.getLockFPS();
        }
        @Override void dispatch(String event, Object item) { zombie.Lua.LuaEventManager.triggerEvent(event, item); }
    }

    /** Features.ALL row. */
    @Guarded("guard")
    static void init() {
        world = new GameWorld();
        lmdActive = () -> Targets.active("LetMeDrive");
        rearm();
        mainMenu();
    }
}

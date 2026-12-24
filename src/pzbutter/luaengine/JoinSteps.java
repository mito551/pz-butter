package pzbutter;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * D7 luaLoadStream: a streamed chunk's join (IsoChunk.doLoadGridsquare) normally runs in one frame. With the feature on, its two square loops
 * (the per-square work with the mod events, and the loot pass) can stop at a square boundary when the frame's budget is spent: the rewritten
 * method spills its locals into an array, parks here and returns; the next frames resume it where it stopped, nearest the front of the queue first, and
 * no new chunk is started while one waits. Everything but the frame boundaries is stock: the order of the work inside a chunk is unchanged.
 * A parked chunk is not "loaded" (not lit, not drawn) until its last step. Single player, main thread, and not while chunkHandoffSlackWork
 * owns the hand-over.
 * The budget (Plan 33 E6) is the backlog's cost, learned from the chunks that had to park, spread over luaLoadDrainMs: at least
 * luaLoadBudgetUs, at most luaLoadMaxFramePct of the recent frame (twice that while the queue is long). A chunk whose predicted
 * rest fits what is left of the budget is not split.
 * Under a frame cap (SlackWork active) the frame itself spends only luaLoadBudgetUs and the parked chunk's steps are a SlackWork
 * producer: they run in the time the cap leaves before the next step, one step at a time, so the load rides on idle time.
 */
public final class JoinSteps {
    private JoinSteps() {}

    static volatile boolean on;
    static int budgetUs = 1500;
    static final long MAX_FRAME_NS = 8_000_000L;
    static final int BACKLOG_ALL = 400, BACKLOG_BURST = 64;
    static int drainMs = 500, maxFramePct = 25;
    /** luaLoadEdgeFirst (Plan 33 E6 Beat): the parked chunk to resume next is the one ahead of the player, in the direction of travel, nearest the screen edge. */
    static boolean edgeFirst;
    static final double EDGE_TILES = 24;   // ponytail: half the visible diagonal at the default zoom; tune per zoom if the order shows gaps
    static java.util.function.Supplier<double[]> playerAt = () -> {
        var p = zombie.characters.IsoPlayer.getInstance();
        return p == null ? null : new double[] { p.getX(), p.getY() };
    };
    static java.util.function.Function<Object, double[]> chunkAt = c -> { var ch = (zombie.iso.IsoChunk) c; return new double[] { ch.wx * 8 + 4, ch.wy * 8 + 4 }; };
    private static double[] lastPos;
    private static double dirX, dirY;

    /** Once a frame: the travel direction, a smoothed step of the player's position. */
    static void trackDirection() {
        double[] now = edgeFirst ? playerAt.get() : null;
        if (now == null) { lastPos = null; dirX = dirY = 0; return; }
        if (lastPos != null) {
            dirX += (now[0] - lastPos[0] - dirX) * 0.25;
            dirY += (now[1] - lastPos[1] - dirY) * 0.25;
        }
        lastPos = now;
    }

    /** The parked chunk to run next: the head, or with edgeFirst the one ahead nearest the edge (those behind come last, nearest first). */
    static Object next() {
        Object head = order.peekFirst();
        if (!edgeFirst || head == null || order.size() < 2 || lastPos == null) return head;
        double len = Math.hypot(dirX, dirY);
        if (len < 0.02) return head;   // standing still: the order they arrived in
        double ux = dirX / len, uy = dirY / len;
        Object best = head;
        double bestCost = Double.MAX_VALUE;
        for (Object c : order) {
            double[] at = chunkAt.apply(c);
            double rx = at[0] - lastPos[0], ry = at[1] - lastPos[1];
            double proj = rx * ux + ry * uy, lateral = Math.abs(-rx * uy + ry * ux);   // along the travel, and off to the side
            double cost = proj > 0 ? Math.abs(proj - EDGE_TILES) + lateral : 1e6 + Math.hypot(rx, ry);
            if (cost < bestCost) { bestCost = cost; best = c; }
        }
        return best;
    }

    /** What a chunk that had to park costs in all; the recent time from one frame() to the next. */
    static long chunkNs, frameNs;
    static final int PHASES = 3;
    /** What each phase of a joined chunk costs, learned from the chunks that had to park (the ledger's pre, square walk and loot phases). */
    static final long[] phaseNs = new long[PHASES];
    private static long lastFrameNs, runStartNs, lastFrameNo;
    private static boolean unsplit;

    static void init() {
        on = Settings.flag("luaLoadStream");
        int b = Settings.num("luaLoadBudgetUs");
        budgetUs = b > 0 ? b : 1500;
        drainMs = 500;
        maxFramePct = 25;
        edgeFirst = Settings.flag("luaLoadEdgeFirst");
        reset();
        WorldExit.join("luaLoadStream", JoinSteps::reset).off(() -> on = false).holds(parked::size).beforeToo();
    }

    /** First frame a chunk has waited since the queue was last empty (-1: none waits). */
    private static long waitingSince = -1;

    /** The parked chunks' steps as slack work. Runs on the game thread, from the frame limiter. ponytail: a step is costed at an eighth of a chunk; learn it per square if the slack runs overshoot. */
    static final SlackWork.Producer SLACK = new SlackWork.Producer() {
        @Override public boolean pending() { return on && !order.isEmpty(); }
        @Override public long nextCostNs() { return Math.max(50_000L, chunkNs / 8); }
        @Override public int ageFrames() { return waitingSince < 0 ? 0 : (int) (SlackWork.frame() - waitingSince); }
        @Override public int maxWaitFrames() { return 10; }
        @Override public void runOne() { slackStep(); }
    };

    /** One slack job: the head chunk runs until its next square boundary past the step's predicted cost, or ends. */
    static void slackStep() {
        Object c = next();
        if (c == null) { waitingSince = -1; return; }
        boolean d = deferring;
        long dl = deadline;
        main = Thread.currentThread();
        deferring = true;
        runChunk = null;
        deadline = clock.getAsLong() + SLACK.nextCostNs();
        try { step(c); }
        finally { deferring = d; deadline = dl; }
        if (order.isEmpty()) waitingSince = -1;
    }

    static final class Parked {
        int state; Object[] saved; boolean active; long spentNs;
        /** Time spent in the runs that started at each anchor (0 = the method start, 1 and 2 = the two square walks). */
        final long[] phase = new long[PHASES];
    }

    private static final IdentityHashMap<Object, Parked> parked = new IdentityHashMap<>();
    private static final ArrayDeque<Object> order = new ArrayDeque<>();
    private static Object running, runChunk;
    private static Thread main;
    private static boolean deferring;
    private static long deadline;

    private static final java.lang.invoke.MethodHandle DO_LOAD = doLoad();
    private static java.lang.invoke.MethodHandle doLoad() {
        try {
            return java.lang.invoke.MethodHandles.lookup().findVirtual(zombie.iso.IsoChunk.class, "doLoadGridsquare", java.lang.invoke.MethodType.methodType(void.class));
        } catch (Throwable t) {
            return null;
        }
    }

    /** Test seams: the game's network classes and chunks do not exist headless. */
    static java.util.function.BooleanSupplier mp = () -> IntroSkip.mp.getAsBoolean();
    static java.util.function.BooleanSupplier slackOwns = () -> ChunkSlack.on;
    static java.util.function.BooleanSupplier loading = () -> zombie.gameStates.GameLoadingState.loader != null;
    static java.util.function.IntSupplier queued = () -> zombie.iso.IsoChunk.loadGridSquare.size();
    static java.util.function.LongSupplier clock = System::nanoTime;
    static Consumer<Object> runner = c -> { try { DO_LOAD.invoke((zombie.iso.IsoChunk) c); } catch (RuntimeException | Error e) { throw e; } catch (Throwable t) { throw new RuntimeException(t); } };
    static BiConsumer<Object, Boolean> setLoaded = (c, v) -> { var ch = (zombie.iso.IsoChunk) c; ch.loaded = v; if (!v) ch.renderFrame = Long.MAX_VALUE; };

    // ---- hooks of the rewritten method (public, Object-typed) ----

    /** Method start: 0 for a fresh join, else the anchor number the parked join stopped at. */
    public static int resumeState(Object c) {
        try {
            if (running != c) return 0;
            Parked p = parked.get(c);
            return p == null ? 0 : p.state;
        } catch (Throwable t) { return 0; }
    }

    public static Object[] savedFor(Object c) {
        Parked p = parked.get(c);
        return p == null ? new Object[0] : p.saved;
    }

    /** At a square boundary: true when the frame's budget is spent. The first call of each run says no, so every step makes progress. */
    public static boolean yieldHere(Object c) {
        try {
            if (!deferring || Thread.currentThread() != main) return false;
            if (runChunk != c) {
                runChunk = c;
                runStartNs = clock.getAsLong();
                Parked p = parked.get(c);
                long rest = chunkNs - (p == null ? 0 : p.spentNs);
                unsplit = chunkNs > 0 && rest > 0 && rest <= deadline - runStartNs;
                return false;
            }
            long now = clock.getAsLong();
            // a chunk predicted to fit is let run on, until it is as far past the budget as it was predicted to be short of it
            return now >= deadline && (!unsplit || now - deadline >= Math.max(0, deadline - runStartNs));
        } catch (Throwable t) { return false; }
    }

    public static void park(Object c, int state, Object[] saved) {
        Parked p = parked.get(c);
        if (p == null) { p = new Parked(); parked.put(c, p); order.addLast(c); }
        if (runChunk == c) p.phase[phaseOf(p.state)] += clock.getAsLong() - runStartNs;
        p.state = state; p.saved = saved; p.active = false;
        SlackWork.register(SLACK);
        if (waitingSince < 0) waitingSince = SlackWork.frame();
        if (runChunk == c) p.spentNs += clock.getAsLong() - runStartNs;
        runChunk = null;
        setLoaded.accept(c, false);
    }

    // ---- frame ----

    /** IsoChunkMap.updateInternal's chunk count: runs the parked chunks' steps for the frame, and starts no new chunk while one still waits. */
    public static int frame(int count, Object map) {
        try {
            if (!on || slackOwns.getAsBoolean() || mp.getAsBoolean() || loading.getAsBoolean()) { deferring = false; lastFrameNs = 0; return count; }
            main = Thread.currentThread();
            int q = queued.getAsInt();
            if (q >= BACKLOG_ALL) { deferring = false; lastFrameNs = 0; finishAll(); return count; }   // a world load or a teleport: stock speed
            long now = clock.getAsLong();
            if (!FrameClock.on || FrameClock.frameNo != lastFrameNo || lastFrameNs == 0) {   // split screen calls once per player: one sample a frame
                if (lastFrameNs != 0 && now - lastFrameNs < 250_000_000L) frameNs = frameNs == 0 ? now - lastFrameNs : FramePacer.ewma(frameNs, now - lastFrameNs);
                lastFrameNs = now;
                lastFrameNo = FrameClock.frameNo;
            }
            long budget = budgetNs(budgetUs * 1000L, q, backlogNs(q), frameNs, drainMs * 1_000_000L, maxFramePct);
            if (SlackWork.active()) budget = Math.min(budget, budgetUs * 1000L);   // the rest of the backlog rides on the cap's idle time (SLACK)
            deadline = now + budget;
            deferring = true;
            runChunk = null;
            trackDirection();
            for (Object c; (c = next()) != null; ) {
                step(c);
                if (parked.containsKey(c)) { if (clock.getAsLong() >= deadline) break; }
            }
            return order.isEmpty() ? count : 0;
        } catch (Throwable t) {
            on = false;
            deferring = false;
            try { finishAll(); } catch (Throwable ignored) { /* dropped below */ }
            return count;
        }
    }

    /** Runs the parked chunk until it parks again or ends. */
    private static void step(Object c) {
        Parked p = parked.get(c);
        if (p == null) { order.remove(c); return; }
        p.active = true;
        running = c; runChunk = null; runStartNs = 0;
        try {
            runner.accept(c);
        } catch (Throwable t) {
            try { zombie.core.logger.ExceptionLogger.logException(t); } catch (Throwable ignored) { /* the join is over either way */ }
            p.active = true;
        } finally {
            running = null;
        }
        if (p.active) {   // the method ran to its end (or threw): the chunk is joined
            if (runChunk == c) { long ran = clock.getAsLong() - runStartNs; p.spentNs += ran; p.phase[phaseOf(p.state)] += ran; }
            learnPhases(p);
            chunkNs = chunkNs == 0 ? p.spentNs : FramePacer.ewma(chunkNs, p.spentNs);
            parked.remove(c);
            order.remove(c);
            setLoaded.accept(c, true);
        }
    }

    static int phaseOf(int state) { return Math.max(0, Math.min(PHASES - 1, state)); }

    private static void learnPhases(Parked p) {
        for (int k = 0; k < PHASES; k++) if (p.phase[k] > 0) phaseNs[k] = phaseNs[k] == 0 ? p.phase[k] : FramePacer.ewma(phaseNs[k], p.phase[k]);
    }

    /** What a chunk parked at p.state still has to do: the rest of its current phase and every later phase, from the learned costs. */
    static long restNs(Parked p) {
        long ns = 0;
        for (int k = phaseOf(p.state); k < PHASES; k++) ns += k == phaseOf(p.state) ? Math.max(0, phaseNs[k] - p.phase[k]) : phaseNs[k];
        return ns > 0 ? ns : Math.max(0, chunkNs - p.spentNs);   // no phase learned yet: the whole-chunk estimate
    }

    /** The cost of what waits: the rest of each parked chunk, and a whole chunk for each queued one. */
    private static long backlogNs(int queuedChunks) {
        long ns = queuedChunks * chunkNs;
        for (Parked p : parked.values()) ns += restNs(p);
        return ns;
    }

    static long budgetNs(long minNs, int queuedChunks, long backlogNs, long frameNs, long drainNs, int maxFramePct) {
        long share = (long) ((double) backlogNs * frameNs / drainNs);
        long cap = frameNs * maxFramePct / 100;
        if (queuedChunks >= BACKLOG_BURST) cap *= 2;
        return Math.min(MAX_FRAME_NS, Math.max(minNs, Math.min(share, cap)));
    }

    private static void finishAll() {
        boolean d = deferring;
        deferring = false;
        try { for (Object c; (c = order.peekFirst()) != null; ) step(c); }
        finally { deferring = d; }
    }

    /** IsoChunkMap.processAllLoadGridSquare (the loading screen's hand-over of everything): finish what waits, join the rest at stock speed. */
    public static void loadAll() {
        try {
            deferring = false;
            finishAll();
        } catch (Throwable t) { on = false; }
    }

    /** Unload, save and store paths of a chunk: a chunk still joining is finished first (main thread only; elsewhere it is left, as a stock chunk could not be there). */
    public static void finishNow(Object c) {
        try {
            if (parked.isEmpty() || !parked.containsKey(c) || running == c) return;
            if (main != null && Thread.currentThread() != main) return;
            boolean d = deferring;
            deferring = false;
            try { while (parked.containsKey(c)) step(c); } finally { deferring = d; }
        } catch (Throwable t) { on = false; }
    }

    /** World exit: the parked chunks are dropped with the world. */
    static void reset() {
        parked.clear(); order.clear(); running = null; runChunk = null; deferring = false; main = null;
        chunkNs = frameNs = lastFrameNs = 0; unsplit = false; waitingSince = -1; java.util.Arrays.fill(phaseNs, 0); lastPos = null; dirX = dirY = 0;
    }

    static int parkedCount() { return parked.size(); }

    /** Test seam: a parked chunk without a join behind it. */
    static void addParkedForTest(Object c) { parked.put(c, new Parked()); order.addLast(c); }
    static void setDirectionForTest(double[] pos, double dx, double dy) { lastPos = pos; dirX = dx; dirY = dy; }
}

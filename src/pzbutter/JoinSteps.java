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
 */
public final class JoinSteps {
    private JoinSteps() {}

    static volatile boolean on;
    static int budgetUs = 1500;
    static final long MAX_FRAME_NS = 8_000_000L;
    static final int BACKLOG_ALL = 400;

    static void init() {
        on = Settings.flag("luaLoadStream");
        int b = Settings.num("luaLoadBudgetUs", 0, 0, 100_000);
        budgetUs = b > 0 ? b : 1500;
        reset();
    }

    private static final class Parked {
        int state; Object[] saved; boolean active;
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
    static java.util.function.BooleanSupplier mp = () -> BootFast.mp.getAsBoolean();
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
            if (runChunk != c) { runChunk = c; return false; }
            return clock.getAsLong() >= deadline;
        } catch (Throwable t) { return false; }
    }

    public static void park(Object c, int state, Object[] saved) {
        Parked p = parked.get(c);
        if (p == null) { p = new Parked(); parked.put(c, p); order.addLast(c); }
        p.state = state; p.saved = saved; p.active = false;
        runChunk = null;
        setLoaded.accept(c, false);
    }

    // ---- frame ----

    /** IsoChunkMap.updateInternal's chunk count: runs the parked chunks' steps for the frame, and starts no new chunk while one still waits. */
    public static int frame(int count, Object map) {
        try {
            if (!on || slackOwns.getAsBoolean() || mp.getAsBoolean() || loading.getAsBoolean()) { deferring = false; return count; }
            main = Thread.currentThread();
            int q = queued.getAsInt();
            if (q >= BACKLOG_ALL) { deferring = false; finishAll(); return count; }   // a world load or a teleport: stock speed
            long budget = Math.min(MAX_FRAME_NS, budgetUs * 1000L * (1 + q / 32));
            deadline = clock.getAsLong() + budget;
            deferring = true;
            runChunk = null;
            for (Object c; (c = order.peekFirst()) != null; ) {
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
        running = c; runChunk = null;
        try {
            runner.accept(c);
        } catch (Throwable t) {
            try { zombie.core.logger.ExceptionLogger.logException(t); } catch (Throwable ignored) { /* the join is over either way */ }
            p.active = true;
        } finally {
            running = null;
        }
        if (p.active) {   // the method ran to its end (or threw): the chunk is joined
            parked.remove(c);
            order.remove(c);
            setLoaded.accept(c, true);
        }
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
    }

    static int parkedCount() { return parked.size(); }
}

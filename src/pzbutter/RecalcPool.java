package pzbutter;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.function.Consumer;

/**
 * D1 parallel + workers, D2 loadWorkers: a streamed chunk's squares are created on the world streamer thread as stock; the rest of
 * IsoChunk.loadInWorldStreamerThread (roof flags, RecalcAllWithNeighbours, dirty flags) runs on a small pool. That part reads and writes only the
 * chunk's own squares (its square getter answers null outside the chunk) except for the stock's one shared square getter, which every
 * worker replaces by its own. Chunks reach IsoChunk.loadGridSquare in the order they were submitted. A pass that throws is run again whole
 * on the streamer thread, as the stock pass (the hand-over then waits for it).
 */
public final class RecalcPool {
    private RecalcPool() {}

    static volatile boolean on;
    static int workers, loadWorkers;

    static void init() {
        on = Settings.flag("parallel");
        workers = Settings.num("workers", 0, 0, 15);
        loadWorkers = Settings.num("loadWorkers", 0, 0, 15);
    }

    // ---- widths (pure) ----

    /** Play width: workers, or half the cores minus one when 0; 1 to 15 and never above the cores minus one. */
    static int width(int workers, int cores) {
        int w = workers > 0 ? workers : cores / 2 - 1;
        return Math.max(1, Math.min(w, Math.min(15, Math.max(1, cores - 1))));
    }

    /** Load width: loadWorkers (1 to 15), or half the cores but never under the play width when 0. */
    static int loadWidth(int loadWorkers, int play, int cores) {
        return loadWorkers > 0 ? Math.min(15, loadWorkers) : Math.max(play, Math.min(15, cores / 2));
    }

    // ---- ordered publisher ----

    /** Releases finished tasks in submit order. A failed head waits until the streamer thread has run it again. */
    static final class OrderedPublisher<T> {
        private static final class Slot<T> { final long seq; T r; Throwable t; boolean done; Slot(long s) { seq = s; } }
        private final ArrayDeque<Slot<T>> q = new ArrayDeque<>();
        private final HashMap<Long, Slot<T>> by = new HashMap<>();

        synchronized void submitted(long seq) { Slot<T> s = new Slot<>(seq); q.addLast(s); by.put(seq, s); }

        synchronized void done(long seq, T r, Throwable t) {
            Slot<T> s = by.get(seq);
            if (s == null) return;
            s.r = r; s.t = t; s.done = true;
        }

        synchronized int size() { return q.size(); }

        /** Publishes finished heads in order. A failed head goes to retry (run by the caller, outside the lock) and then publishes; with retry null it stays. */
        void drainTo(Consumer<T> publish, Consumer<T> retry) {
            for (;;) {
                Slot<T> h;
                T again;
                synchronized (this) {
                    h = q.peekFirst();
                    if (h == null || !h.done) return;
                    if (h.t == null) { q.pollFirst(); by.remove(h.seq); publish.accept(h.r); continue; }
                    if (retry == null) return;
                    again = h.r;
                }
                try { retry.accept(again); } catch (Throwable t) { /* the retry reports its own failure */ }
                synchronized (this) { h.t = null; }
            }
        }
    }

    // ---- pool ----

    static final class RecalcThread extends Thread {
        final Object getter;
        volatile boolean phase2;
        RecalcThread(Runnable r, String name, Object getter) { super(r, name); this.getter = getter; setDaemon(true); }
    }

    private static final OrderedPublisher<zombie.iso.IsoChunk> PUB = new OrderedPublisher<>();
    private static java.util.concurrent.ThreadPoolExecutor pool;
    private static long nextSeq;
    private static int threadNo;
    private static volatile Thread streamer, retrying;
    private static zombie.iso.IsoChunk justOffloaded;
    private static volatile boolean broken;

    /** Test seams: the game's network classes do not initialise headless. */
    static java.util.function.BooleanSupplier mp = () -> BootFast.mp.getAsBoolean();
    static java.util.function.BooleanSupplier loading = () -> zombie.gameStates.GameLoadingState.loader != null;
    static int cores = Runtime.getRuntime().availableProcessors();
    static java.util.function.Supplier<Object> newGetter = RecalcPool::reflectGetter;

    private static Object reflectGetter() {
        try {
            var c = Class.forName("zombie.iso.IsoChunk$ChunkGetter").getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (Throwable t) {
            return null;
        }
    }

    /** The width in force now: the load width while the loader thread exists, else the play width. 1 means stock. */
    static int widthNow() {
        int play = width(workers, cores);
        return loading.getAsBoolean() ? loadWidth(loadWorkers, play, cores) : play;
    }

    private static synchronized java.util.concurrent.ThreadPoolExecutor pool(int w) {
        if (pool == null) {
            pool = new java.util.concurrent.ThreadPoolExecutor(w, w, 10, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
                Object g = newGetter.get();
                if (g == null) throw new IllegalStateException("no chunk getter");
                return new RecalcThread(r, "PZB Recalc " + (++threadNo), g);
            });
            pool.allowCoreThreadTimeOut(true);
        }
        if (pool.getMaximumPoolSize() < w) { pool.setMaximumPoolSize(w); pool.setCorePoolSize(w); }
        else if (pool.getCorePoolSize() != w) { pool.setCorePoolSize(w); pool.setMaximumPoolSize(w); }
        return pool;
    }

    // ---- hooks (public: called from the rewritten game classes) ----

    /** IsoChunk.loadInWorldStreamerThread, first thing: a worker continues after the square creation the streamer already did. */
    public static boolean skipHead() {
        return Thread.currentThread() instanceof RecalcThread r && r.phase2;
    }

    /**
     * After the square creation: hands the rest of the pass to the pool and returns true, or false to run it here (stock). Only the streamer
     * thread offloads, in single player, with a pool wider than one.
     */
    public static boolean offload(zombie.iso.IsoChunk c) {
        try {
            Thread me = Thread.currentThread();
            if (!on || broken || me != streamer || me == retrying) return false;
            int w = widthNow();
            if (w <= 1 || mp.getAsBoolean()) return false;
            var p = pool(w);
            while (PUB.size() >= 4 * w) {   // the pool is behind: keep order and memory bounded by waiting, publishing what finished
                PUB.drainTo(RecalcPool::add, RecalcPool::again);
                try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            long seq;
            synchronized (PUB) { seq = ++nextSeq; PUB.submitted(seq); }
            try {
                p.execute(() -> run(seq, c));
            } catch (Throwable t) {   // rejected: take it back and run the pass here
                PUB.done(seq, c, null);
                justOffloaded = null;
                PUB.drainTo(RecalcPool::add, RecalcPool::again);
                return false;
            }
            justOffloaded = c;
            return true;
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    private static void run(long seq, zombie.iso.IsoChunk c) {
        RecalcThread me = (RecalcThread) Thread.currentThread();
        Throwable err = null;
        me.phase2 = true;
        try { c.loadInWorldStreamerThread(); } catch (Throwable t) { err = t; } finally { me.phase2 = false; }
        PUB.done(seq, c, err);
        PUB.drainTo(RecalcPool::add, null);
    }

    private static void add(zombie.iso.IsoChunk c) { zombie.iso.IsoChunk.loadGridSquare.add(c); }

    /** The stock pass again, whole, on this thread (it publishes after, as the stock does when the pass threw). */
    private static void again(zombie.iso.IsoChunk c) {
        Thread me = Thread.currentThread();
        retrying = me;
        try { c.loadInWorldStreamerThread(); }
        catch (Throwable t) { zombie.core.logger.ExceptionLogger.logException(t); }
        finally { retrying = null; }
    }

    /** The chunk-getter operand: the stock static for any thread but a worker, whose own getter replaces it. */
    public static Object getter(Object stock) {
        return Thread.currentThread() instanceof RecalcThread r ? r.getter : stock;
    }

    /** DoChunkAlways: replaces the add to loadGridSquare; an offloaded chunk is published by the pool, others keep the order behind it. */
    public static void publish(zombie.iso.IsoChunk c) {
        try {
            if (justOffloaded == c) { justOffloaded = null; return; }
            if (on && PUB.size() > 0) {
                long seq;
                synchronized (PUB) { seq = ++nextSeq; PUB.submitted(seq); }
                PUB.done(seq, c, null);
                PUB.drainTo(RecalcPool::add, Thread.currentThread() == streamer ? RecalcPool::again : null);
                return;
            }
        } catch (Throwable t) { broken = true; }
        add(c);
    }

    /** The streamer thread's loop start: remembers the thread and publishes what the pool finished, running failed passes again. */
    public static void tick() {
        try {
            streamer = Thread.currentThread();
            if (PUB.size() > 0) PUB.drainTo(RecalcPool::add, RecalcPool::again);
        } catch (Throwable t) { broken = true; }
    }

    /** WorldStreamer.isBusy: a chunk in the pool counts as work. */
    public static boolean busy(boolean stock) {
        return stock || PUB.size() > 0;
    }

    /** WorldStreamer.stop, after the thread has ended: everything in the pool is finished and published (the stock thread finishes its chunk too). */
    public static void stopped() {
        try {
            long end = System.nanoTime() + 30_000_000_000L;
            while (PUB.size() > 0 && System.nanoTime() < end) {
                PUB.drainTo(RecalcPool::add, RecalcPool::again);
                if (PUB.size() > 0) try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        } catch (Throwable t) { broken = true; }
        streamer = null;
        justOffloaded = null;
    }
}

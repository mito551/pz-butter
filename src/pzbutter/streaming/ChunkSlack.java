package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.IdentityHashMap;

/**
 * D5 chunkHandoffSlackWork (and D6 chunkHandoffForceAnyFrame): while a frame cap leaves slack and fewer chunks wait than the backlog
 * threshold, IsoChunkMap.updateInternal hands no chunk over inside the frame; the chunks are joined one at a time from the frame's spare time
 * (SlackWork) by running the stock updateInternal limited to one chunk. A larger backlog (world load, teleport) keeps the stock in-frame path.
 * Plan 33 E3: the waiting chunk is sized before it is offered a window (a town chunk costs many times a forest one): the learned time
 * per square times its squares, averaged with the running mean of whole hand-overs. The queue is first in, first out, so the sized
 * chunk is the one the next run takes.
 */
public final class ChunkSlack {
    private ChunkSlack() {}

    static volatile boolean on, forceAny;
    /** Backlog threshold override; 0 = max(12, 3 x the chunk grid width), 24 at the default width 8 (C-365). */
    static int backlog = 0;
    static java.util.function.IntSupplier gridWidth = () -> zombie.iso.IsoChunkMap.chunkGridWidth;
    static int thresholdFor(int width) { return Math.max(12, 3 * width); }
    static int threshold() { return backlog > 0 ? backlog : thresholdFor(gridWidth.getAsInt()); }
    private static final class Cfg { static final int MAX_WAIT = Settings.num("chunkHandoffSlackMaxWait"); }
    private static final MethodHandle UPDATE = update();
    private static final IdentityHashMap<Object, Prod> PRODS = new IdentityHashMap<>();
    private static boolean inRun;

    static void init() {
        on = Settings.flag("chunkHandoffSlackWork");
        forceAny = Settings.flag("chunkHandoffForceAnyFrame");
        backlog = 0;
        PRODS.clear();
        WorldExit.join("chunkHandoffSlackWork", ChunkSlack::reset).off(() -> on = false).holds(PRODS::size).beforeToo();
    }

    private static MethodHandle update() {
        try {
            var l = Game.lookup(zombie.iso.IsoChunkMap.class);
            return l.findVirtual(zombie.iso.IsoChunkMap.class, "updateInternal", MethodType.methodType(void.class));
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when the slack path takes over now: a cap is on, single player, and fewer than the backlog threshold wait. */
    static boolean slackNow(int queued) {
        return on && SlackWork.active() && queued < threshold() && ready.getAsBoolean();
    }

    /** The hand-over handle was found and this is single player. A test seam: the game's network classes do not initialise headless. */
    static java.util.function.BooleanSupplier ready = () -> UPDATE != null && !zombie.network.GameClient.client && !zombie.network.GameServer.server;

    /** The slack run is in progress: updateInternal stops after the hand-over (the grid-wide update after it belongs to the frame). */
    public static boolean inRun() { return inRun; }

    /** World exit: forget the chunk maps. */
    static void reset() { PRODS.clear(); inRun = false; }

    /** updateInternal's chunk count for this frame (stock: 1 + queued * 3 / width): 0 when the slack path owns the queue, 1 inside its run. */
    public static int handoffCount(int count, Object map) {
        try {
            count = JoinSteps.frame(count, map);   // luaLoadStream: parked joins first (a no-op unless it is on)
            if (inRun) return Math.min(count, 1);
            if (count <= 0 || !slackNow(zombie.iso.IsoChunk.loadGridSquare.size())) return count;
            Prod p = PRODS.get(map);
            if (p == null) PRODS.put(map, p = new Prod(map));
            if (p.ageFrames() >= 4 * Cfg.MAX_WAIT) return count;   // the spare time never came (frames over the cap): hand over in the frame
            SlackWork.register(p);
            return 0;
        } catch (Throwable t) {
            on = false;
            return count;
        }
    }

    /** What one hand-over teaches and predicts. Until a chunk with squares has been timed, the whole-hand-over estimate stands. */
    static final class Sizes {
        private final SlackWork.Cost whole = new SlackWork.Cost(), perSquare = new SlackWork.Cost();
        private boolean sized;

        void learn(long ns, int squares) {
            whole.learn(ns);
            if (squares > 0) { perSquare.learn(ns / squares); sized = true; }
        }

        long estimate(int squares) { return !sized || squares <= 0 ? whole.estimate() : (perSquare.estimate() * squares + whole.mean()) / 2; }
    }

    /** The Java queue inside the game's capped queue, which has no peek of its own. */
    static final java.lang.invoke.VarHandle QUEUE = Game.field(zombie.util.CappedConcurrentQueue.class, "queue", java.util.concurrent.ConcurrentLinkedQueue.class);

    private static int squaresOfNext() {
        if (QUEUE == null) return 0;
        if (!(((java.util.concurrent.ConcurrentLinkedQueue<?>) QUEUE.get(zombie.iso.IsoChunk.loadGridSquare)).peek() instanceof zombie.iso.IsoChunk c) || c.squares == null) return 0;
        int n = 0;
        for (zombie.iso.IsoGridSquare[] level : c.squares)
            if (level != null)
                for (zombie.iso.IsoGridSquare s : level)
                    if (s != null) n++;
        return n;
    }

    private static final class Prod implements SlackWork.Producer {
        final Object map;
        final Sizes cost = new Sizes();
        long waitingSince = -1;

        Prod(Object map) { this.map = map; cost.learn(1_500_000L, 0); }

        @Override public boolean pending() {
            boolean p = on && !zombie.iso.IsoChunk.loadGridSquare.isEmpty();
            if (!p) waitingSince = -1; else if (waitingSince < 0) waitingSince = SlackWork.frame();
            return p;
        }
        @Override public long nextCostNs() { return cost.estimate(squaresOfNext()); }
        @Override public int ageFrames() { return waitingSince < 0 ? 0 : (int) (SlackWork.frame() - waitingSince); }
        @Override public int maxWaitFrames() { return Cfg.MAX_WAIT; }
        @Override public boolean forceAnyFrame() { return forceAny; }
        @Override public void runOne() {
            int squares = squaresOfNext();
            long t0 = System.nanoTime();
            inRun = true;
            try {
                UPDATE.invoke((zombie.iso.IsoChunkMap) map);
            } catch (Throwable t) {
                throw t instanceof RuntimeException r ? r : new RuntimeException(t);
            } finally {
                inRun = false;
            }
            cost.learn(System.nanoTime() - t0, squares);
            waitingSince = -1;
        }
    }
}

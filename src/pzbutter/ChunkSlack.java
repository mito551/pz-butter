package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.IdentityHashMap;

/**
 * D5 chunkHandoffSlackWork (and D6 chunkHandoffForceAnyFrame): while a frame cap leaves slack and fewer chunks wait than the backlog
 * threshold, IsoChunkMap.updateInternal hands no chunk over inside the frame; the chunks are joined one at a time from the frame's spare time
 * (SlackWork) by running the stock updateInternal limited to one chunk. A larger backlog (world load, teleport) keeps the stock in-frame path.
 */
public final class ChunkSlack {
    private ChunkSlack() {}

    static volatile boolean on, forceAny;
    static int backlog = 24, maxWait = 6;
    private static final MethodHandle UPDATE = update();
    private static final IdentityHashMap<Object, Prod> PRODS = new IdentityHashMap<>();
    private static boolean inRun;

    static void init() {
        on = Settings.flag("chunkHandoffSlackWork");
        forceAny = Settings.flag("chunkHandoffForceAnyFrame");
        backlog = Settings.num("chunkHandoffSlackBacklog", 24, 1, 10_000);
        maxWait = Settings.num("chunkHandoffSlackMaxWait", 6, 1, 600);
        PRODS.clear();
    }

    private static MethodHandle update() {
        try {
            var l = MethodHandles.privateLookupIn(zombie.iso.IsoChunkMap.class, MethodHandles.lookup());
            return l.findVirtual(zombie.iso.IsoChunkMap.class, "updateInternal", MethodType.methodType(void.class));
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when the slack path takes over now: a cap is on, single player, and fewer than the backlog threshold wait. */
    static boolean slackNow(int queued) {
        return on && SlackWork.active() && queued < backlog && ready.getAsBoolean();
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
            if (p.ageFrames() >= 4 * maxWait) return count;   // the spare time never came (frames over the cap): hand over in the frame
            SlackWork.register(p);
            return 0;
        } catch (Throwable t) {
            on = false;
            return count;
        }
    }

    private static final class Prod implements SlackWork.Producer {
        final Object map;
        final SlackWork.Cost cost = new SlackWork.Cost();
        long waitingSince = -1;

        Prod(Object map) { this.map = map; cost.learn(1_500_000L); }

        @Override public boolean pending() {
            boolean p = on && !zombie.iso.IsoChunk.loadGridSquare.isEmpty();
            if (!p) waitingSince = -1; else if (waitingSince < 0) waitingSince = SlackWork.frame();
            return p;
        }
        @Override public long nextCostNs() { return cost.estimate(); }
        @Override public int ageFrames() { return waitingSince < 0 ? 0 : (int) (SlackWork.frame() - waitingSince); }
        @Override public int maxWaitFrames() { return maxWait; }
        @Override public boolean forceAnyFrame() { return forceAny; }
        @Override public void runOne() {
            long t0 = System.nanoTime();
            inRun = true;
            try {
                UPDATE.invoke((zombie.iso.IsoChunkMap) map);
            } catch (Throwable t) {
                throw t instanceof RuntimeException r ? r : new RuntimeException(t);
            } finally {
                inRun = false;
            }
            cost.learn(System.nanoTime() - t0);
            waitingSince = -1;
        }
    }
}

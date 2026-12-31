package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import org.joml.Vector3f;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.util.CappedConcurrentQueue;
import zombie.vehicles.BaseVehicle;

public final class ChunkPacer {
    private ChunkPacer() {}

    static final Guard guard = new Guard("chunkPacing");
    static final int MAX_ORDER_ERRORS = 3;
    static final long REST_JOIN_NS = 8_000_000L;
    static final long REST_SCROLL_DUR_NS = 200_000L;
    static final long REST_SCROLL_WINDOW_NS = 6_000_000L;
    static final float MAX_AHEAD_TILES = 24f;

    public static volatile boolean inUpdate;
    public static volatile Thread enterThread;
    public static volatile Object queueRef;

    public static volatile int divisor;
    public static volatile long budgetNs;
    /** chunkHandoffBacklogLimit: a queue longer than this is not paced; 0 = the chunk map's width, at least 16. */
    public static volatile int backlogLimit;
    /** G1: ahead-first handoff ordering, distance-based urgent bypass (tiles, 0 = off), and single-frame rest. */
    public static volatile boolean orderOn;
    public static volatile int urgentTiles;
    public static volatile boolean restOn;

    public static volatile long lastFrameNo = -1;
    public static volatile int finishedThisFrame;
    public static volatile long spentThisFrameNs;
    public static volatile boolean heldThisFrame;
    public static volatile long meanJoinNs;

    // G1 per-frame state (main thread only)
    static long prevFrameJoinNs;
    static long lastScrollNs, lastScrollDurNs;
    static boolean prevWasRest, restedThisFrame;
    static int urgentReady;
    static int orderErrors;
    private static final ArrayList<IsoChunk> orderScratch = new ArrayList<>(32);
    private static final float[] pX = new float[4], pY = new float[4], aX = new float[4], aY = new float[4], tmpAhead = new float[2];
    private static final Vector3f tmpFwd = new Vector3f();

    // stats
    public static volatile long joins;
    public static volatile long framesHeld;
    public static volatile long restFrames;
    public static volatile long urgentTakes;
    public static volatile int maxQueueDepth;
    /** Last observed queue depth (0 when the pacing hooks are off or never polled). */
    public static volatile int lastQueueDepth;

    private static volatile long joinStartNs;
    private static volatile long queueDepthFrame = -1L;

    static { WorldExit.join("chunkHandoffOrder", ChunkPacer::resetWorld); }

    static void resetWorld() {
        prevFrameJoinNs = 0L;
        lastScrollNs = 0L;
        lastScrollDurNs = 0L;
        prevWasRest = false;
        restedThisFrame = false;
        urgentReady = 0;
        orderErrors = 0;
        orderScratch.clear();
    }

    static void init() {
        try {
            divisor = Settings.num("chunkHandoffDivisor");
            budgetNs = (long) SquareDefer.presetHandoffBudgetUs(Settings.num("driveStrength"), Settings.num("chunkHandoffFrameBudgetUs")) * 1000L;
            backlogLimit = Settings.num("chunkHandoffBacklogLimit");
            orderOn = Settings.flag("chunkHandoffOrder");
            urgentTiles = Settings.num("chunkHandoffUrgentTiles");
            restOn = Settings.flag("chunkHandoffRest");
            orderErrors = 0;
            if (backlogLimit > 0) Log.say("chunkHandoffBacklogLimit: joins paced while at most " + backlogLimit + " chunks wait");
            // chunkHandoffSlackMaxWait not built: the first join of each frame already guarantees progress.
            guard.on = Settings.enabled && (divisor > 0 || budgetNs > 0 || orderOn || urgentTiles > 0 || restOn);
        } catch (Throwable t) {
            guard.fail(t);
            guard.on = false;
        }
    }

    /** Pure ahead point: player + vehicle forward * min(24, kmh / 4). */
    static void aheadPoint(float px, float py, float fwdX, float fwdY, float kmh, float[] out) {
        float lead = kmh > 0f && (fwdX != 0f || fwdY != 0f) ? Math.min(MAX_AHEAD_TILES, kmh * 0.25f) : 0f;
        out[0] = px + fwdX * lead;
        out[1] = py + fwdY * lead;
    }

    /** Pure urgency check: chunk centre within {@code urgentTiles} of any player point. */
    static boolean isUrgentChunk(int wx, int wy, float[] px, float[] py, int nPlayers, int tiles) {
        if (tiles <= 0 || nPlayers <= 0) return false;
        float cx = wx * 8 + 4, cy = wy * 8 + 4;
        float r2 = (float) tiles * tiles;
        for (int i = 0; i < nPlayers; i++) {
            float dx = cx - px[i], dy = cy - py[i];
            if (dx * dx + dy * dy <= r2) return true;
        }
        return false;
    }

    /** Minimum squared distance from chunk centre to any of the {@code nPlayers} points. */
    static float minDistSq(int wx, int wy, float[] x, float[] y, int nPlayers) {
        float cx = wx * 8 + 4, cy = wy * 8 + 4;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < nPlayers; i++) {
            float dx = cx - x[i], dy = cy - y[i];
            float d2 = dx * dx + dy * dy;
            if (d2 < best) best = d2;
        }
        return best;
    }

    /**
     * Sorts {@code items} in place: urgent chunks first (nearest player), then non-urgent by distance to ahead point.
     * Returns the number of urgent chunks placed at the front.
     */
    static <T> int orderChunks(List<T> items, ToIntFunction<T> wxFn, ToIntFunction<T> wyFn,
                               float[] px, float[] py, float[] ax, float[] ay, int nPlayers, int tiles) {
        int n = items.size();
        if (n <= 0 || nPlayers <= 0) return 0;
        if (n > 1) {
            items.sort((c1, c2) -> {
                int x1 = wxFn.applyAsInt(c1), y1 = wyFn.applyAsInt(c1);
                int x2 = wxFn.applyAsInt(c2), y2 = wyFn.applyAsInt(c2);
                boolean u1 = isUrgentChunk(x1, y1, px, py, nPlayers, tiles);
                boolean u2 = isUrgentChunk(x2, y2, px, py, nPlayers, tiles);
                if (u1 != u2) return u1 ? -1 : 1;
                return u1
                    ? Float.compare(minDistSq(x1, y1, px, py, nPlayers), minDistSq(x2, y2, px, py, nPlayers))
                    : Float.compare(minDistSq(x1, y1, ax, ay, nPlayers), minDistSq(x2, y2, ax, ay, nPlayers));
            });
        }
        int urgent = 0;
        if (tiles > 0) {
            for (int i = 0; i < n; i++) {
                T c = items.get(i);
                if (isUrgentChunk(wxFn.applyAsInt(c), wyFn.applyAsInt(c), px, py, nPlayers, tiles)) urgent++;
                else break;
            }
        }
        return urgent;
    }

    /** Pure rest-frame truth table (G1): skip 1 frame when queue <= 1 row, no urgent chunk, no back-to-back rest, after heavy join or recent scroll. */
    static boolean shouldRest(int queued, int gridWidth, int backlogLimit, boolean hasUrgent,
                              long prevJoinNs, long lastScrollNs, long lastScrollDurNs, long nowNs, boolean prevWasRest) {
        if (prevWasRest || hasUrgent || queued <= 0) return false;
        int row = Math.max(gridWidth, 1);
        int lim = backlogLimit > 0 ? backlogLimit : Math.max(gridWidth, 16);
        if (queued > row || queued > lim) return false;
        if (prevJoinNs > REST_JOIN_NS) return true;
        return lastScrollDurNs > REST_SCROLL_DUR_NS && lastScrollNs > 0L && (nowNs - lastScrollNs) <= REST_SCROLL_WINDOW_NS;
    }

    /** Records a map scroll (IsoChunkMap.ProcessChunkPos) for G1 rest-frame gating. */
    public static void noteScroll(long startNs) {
        if (!restOn || startNs == 0L) return;
        long now = System.nanoTime();
        long dur = now - startNs;
        if (dur > REST_SCROLL_DUR_NS) {
            lastScrollNs = now;
            lastScrollDurNs = dur;
        }
    }

    private static int gatherPlayers(float[] px, float[] py, float[] ax, float[] ay) {
        int n = 0;
        IsoPlayer[] ps = IsoPlayer.players;
        if (ps == null) return 0;
        for (int i = 0; i < ps.length && n < 4; i++) {
            IsoPlayer p = ps[i];
            if (p == null) continue;
            float x = p.getX(), y = p.getY();
            px[n] = x;
            py[n] = y;
            BaseVehicle v = p.getVehicle();
            if (v != null) {
                float kmh = Math.abs(v.getCurrentSpeedKmHour());
                v.getForwardVector(tmpFwd);
                float len = (float) Math.hypot(tmpFwd.x, tmpFwd.z);
                if (len > 1e-4f) aheadPoint(x, y, tmpFwd.x / len, tmpFwd.z / len, kmh, tmpAhead);
                else { tmpAhead[0] = x; tmpAhead[1] = y; }
                ax[n] = tmpAhead[0];
                ay[n] = tmpAhead[1];
            } else {
                ax[n] = x;
                ay[n] = y;
            }
            n++;
        }
        return n;
    }

    /** Shared urgency check for Viewpoint's VpChunkPacer when chunkHandoffUrgentTiles > 0. */
    static boolean isAnyUrgent(int[] wx, int[] wy, int count) {
        int tiles = urgentTiles;
        if (tiles <= 0 || wx == null || wy == null || count <= 0) return false;
        try {
            int np = gatherPlayers(pX, pY, aX, aY);
            if (np == 0) return false;
            int n = Math.min(count, Math.min(wx.length, wy.length));
            for (int i = 0; i < n; i++) {
                if (isUrgentChunk(wx[i], wy[i], pX, pY, np, tiles)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void noteOrderError(Throwable t) {
        if (++orderErrors >= MAX_ORDER_ERRORS) {
            orderOn = false;
            restOn = false;
            Log.say("chunkHandoffOrder: disabled for session after " + MAX_ORDER_ERRORS + " errors (" + t + "); plain pacing stays on");
        }
    }

    private static void reorderLiveQueue() {
        if ((!orderOn && urgentTiles <= 0) || VpChunkPacer.isVpTaking()) return;
        if (GameClient.client || GameServer.server) return;
        CappedConcurrentQueue<IsoChunk> q = IsoChunk.loadGridSquare;
        if (q == null || q.isEmpty()) return;
        orderScratch.clear();
        try {
            IsoChunk c;
            while ((c = q.poll()) != null) orderScratch.add(c);
            if (orderScratch.isEmpty()) return;
            int np = gatherPlayers(pX, pY, aX, aY);
            if (np > 0) {
                if (orderOn) {
                    urgentReady = orderChunks(orderScratch, ch -> ch.wx, ch -> ch.wy, pX, pY, aX, aY, np, urgentTiles);
                } else if (urgentTiles > 0) {
                    // Urgent bypass without full reordering: move urgent chunks to head preserving relative order
                    urgentReady = orderChunks(orderScratch, ch -> ch.wx, ch -> ch.wy, pX, pY, pX, pY, np, urgentTiles);
                }
            }
        } catch (Throwable t) {
            noteOrderError(t);
        } finally {
            for (int i = 0; i < orderScratch.size(); i++) q.add(orderScratch.get(i));
            orderScratch.clear();
        }
    }

    /** Pure decision. */
    public static boolean hold(int finishedThisFrame, int queued, int gridWidth, long sinceFrameStartNs, long meanJoinNs, int divisor, long budgetNs) {
        if (finishedThisFrame < 1) return false;
        if (queued > (backlogLimit > 0 ? backlogLimit : Math.max(gridWidth, 16))) return false;
        boolean divisorHolds = divisor > 0 && finishedThisFrame >= 1 + queued / divisor;
        boolean budgetHolds = budgetNs > 0 && sinceFrameStartNs <= 1_000_000_000L && sinceFrameStartNs + meanJoinNs > budgetNs;
        return divisorHolds || budgetHolds || !FrameBudget.take(FrameBudget.Lane.CHUNK_HANDOFF, meanJoinNs);
    }

    static java.util.function.BooleanSupplier queueIsEmpty = () -> IsoChunk.loadGridSquare.isEmpty();   // replaced in tests

    /** True when nothing waits in the hand-off queue, read from the game's queue so it needs no pacing hook. */
    @Guarded(value = "guard", orElse = "true")   // unknown: the settle goes by frame times, as before
    public static boolean queueEmpty() {
        return queueIsEmpty.getAsBoolean();
    }

    @Guarded("guard")
    public static void enter() {
        long fn = FrameClock.frameNo;
        if (fn != lastFrameNo) {
            prevFrameJoinNs = spentThisFrameNs;
            prevWasRest = restedThisFrame;
            restedThisFrame = false;
            urgentReady = 0;
            lastFrameNo = fn;
            finishedThisFrame = 0;
            spentThisFrameNs = 0;
            heldThisFrame = false;
        }
        // Reorder BEFORE setting inUpdate=true so our own drain polls bypass onPoll()
        reorderLiveQueue();
        inUpdate = true;
        enterThread = Thread.currentThread();
        if (queueRef == null) queueRef = IsoChunk.loadGridSquare;
    }

    @Guarded("guard")
    public static void exit() {
        inUpdate = false;
        enterThread = null;
    }

    @Guarded("guard")
    public static void joinStart() {
        if (!inUpdate) return;
        if (Thread.currentThread() != enterThread) return;
        joinStartNs = System.nanoTime();
    }

    @Guarded("guard")
    public static void joinEnd() {
        if (!inUpdate) return;
        if (Thread.currentThread() != enterThread) return;
        long s = joinStartNs;
        if (s != 0) {
            joinStartNs = 0;
            long dur = System.nanoTime() - s;
            if (Spans.guard.on) Spans.add(Spans.CHUNK, s, s + dur);
            PerfProfile.note(PerfProfile.Cause.CHUNK, s + dur);
            if (meanJoinNs == 0) meanJoinNs = dur;
            else meanJoinNs = (meanJoinNs * 15 + dur) / 16;
            spentThisFrameNs += dur;
            FrameBudget.spent(FrameBudget.Lane.CHUNK_HANDOFF, dur);
            finishedThisFrame++;
            joins++;
        }
    }

    /** Record a chunk join timed by an external intake pacer (e.g. VpChunkPacer). */
    static void noteExternalJoin(long durNs, int queued) {
        if (durNs <= 0L) return;
        if (meanJoinNs == 0) meanJoinNs = durNs;
        else meanJoinNs = (meanJoinNs * 15 + durNs) / 16;
        joins++;
        noteExternalQueue(queued);
    }

    static void noteExternalQueue(int queued) {
        lastQueueDepth = queued;
        if (queued > maxQueueDepth) maxQueueDepth = queued;
    }

    static void noteExternalHold() {
        framesHeld++;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean onPoll(Object queue) {
        if (!guard.on) return false;
        if (VpChunkPacer.isVpTaking()) return false;
        if (!inUpdate) return false;
        if (Thread.currentThread() != enterThread) return false;
        if (queue != queueRef) return false;
        if (FrameClock.frameStartNs == 0) return false;
        try {
            int queued = 0;
            if (queue instanceof CappedConcurrentQueue) {
                queued = ((CappedConcurrentQueue) queue).size();
            }
            lastQueueDepth = queued;
            if (FrameClock.frameNo != queueDepthFrame) {
                queueDepthFrame = FrameClock.frameNo;
                if (queued > maxQueueDepth) maxQueueDepth = queued;
            }
            int gw = IsoChunkMap.chunkGridWidth;
            boolean sp = !GameClient.client && !GameServer.server;
            if (sp && restOn && finishedThisFrame == 0 && !ArrivalBurst.active) {
                if (restedThisFrame) return true;
                try {
                    if (shouldRest(queued, gw, backlogLimit, urgentReady > 0, prevFrameJoinNs, lastScrollNs, lastScrollDurNs, System.nanoTime(), prevWasRest)) {
                        restedThisFrame = true;
                        restFrames++;
                        return true;
                    }
                } catch (Throwable t) { noteOrderError(t); }
            }
            if (sp && urgentTiles > 0 && finishedThisFrame < urgentReady) {
                urgentTakes++;
                return false;
            }
            if (divisor <= 0 && budgetNs <= 0 && !FrameBudget.guard.on) return false;
            // Compare time actually spent on chunk joins this frame (not elapsed time since frame start, which was always > 3ms and killed divisor=5)
            boolean h = !ArrivalBurst.active && hold(finishedThisFrame, queued, gw, spentThisFrameNs, meanJoinNs, divisor, budgetNs);
            if (h) {
                if (!heldThisFrame) {
                    heldThisFrame = true;
                    framesHeld++;
                }
                return true;
            }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    public static String drain() {
        long j = joins, m = meanJoinNs, fh = framesHeld, rf = restFrames, ut = urgentTakes;
        int q = maxQueueDepth;
        joins = 0; framesHeld = 0; restFrames = 0; urgentTakes = 0; maxQueueDepth = 0;
        String base = String.format(java.util.Locale.ROOT, Log.PREFIX + "chunk pacing: %d joins (mean %.2f ms), %d frames held, max queue %d", j, m / 1e6, fh, q);
        return (rf > 0 || ut > 0) ? base + ", " + rf + " rest, " + ut + " urgent" : base;
    }

    static void resetForTest() {
        inUpdate = false;
        enterThread = null;
        queueRef = null;
        lastFrameNo = -1;
        finishedThisFrame = 0;
        spentThisFrameNs = 0;
        heldThisFrame = false;
        meanJoinNs = 0;
        joins = 0;
        framesHeld = 0;
        restFrames = 0;
        urgentTakes = 0;
        maxQueueDepth = 0;
        lastQueueDepth = 0;
        joinStartNs = 0;
        queueDepthFrame = -1L;
        divisor = 0;
        budgetNs = 0;
        backlogLimit = 0;
        orderOn = false;
        urgentTiles = 0;
        restOn = false;
        resetWorld();
        guard.on = false;
    }
}

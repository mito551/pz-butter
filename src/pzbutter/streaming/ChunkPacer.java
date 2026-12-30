package pzbutter;

import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.util.CappedConcurrentQueue;

public final class ChunkPacer {
    private ChunkPacer() {}

    static final Guard guard = new Guard("chunkPacing");

    public static volatile boolean inUpdate;
    public static volatile Thread enterThread;
    public static volatile Object queueRef;

    public static volatile int divisor;
    public static volatile long budgetNs;
    /** chunkHandoffBacklogLimit: a queue longer than this is not paced; 0 = the chunk map's width, at least 16. */
    public static volatile int backlogLimit;

    public static volatile long lastFrameNo = -1;
    public static volatile int finishedThisFrame;
    public static volatile long spentThisFrameNs;
    public static volatile boolean heldThisFrame;
    public static volatile long meanJoinNs;

    // stats
    public static volatile long joins;
    public static volatile long framesHeld;
    public static volatile int maxQueueDepth;
    /** Last observed queue depth (0 when the pacing hooks are off or never polled). */
    public static volatile int lastQueueDepth;

    private static volatile long joinStartNs;
    private static volatile long queueDepthFrame = -1L;

    static void init() {
        try {
            divisor = Settings.num("chunkHandoffDivisor");
            budgetNs = (long) Settings.num("chunkHandoffFrameBudgetUs") * 1000L;
            backlogLimit = Settings.num("chunkHandoffBacklogLimit");
            if (backlogLimit > 0) Log.say("chunkHandoffBacklogLimit: joins paced while at most " + backlogLimit + " chunks wait");
            // chunkHandoffSlackMaxWait not built: the first join of each frame already guarantees progress.
            guard.on = Settings.enabled && (divisor > 0 || budgetNs > 0);
        } catch (Throwable t) {
            guard.fail(t);
            guard.on = false;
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
        inUpdate = true;
        enterThread = Thread.currentThread();
        if (queueRef == null) queueRef = IsoChunk.loadGridSquare;
        long fn = FrameClock.frameNo;
        if (fn != lastFrameNo) {
            lastFrameNo = fn;
            finishedThisFrame = 0;
            spentThisFrameNs = 0;
            heldThisFrame = false;
        }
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
        long j = joins, m = meanJoinNs, fh = framesHeld;
        int q = maxQueueDepth;
        joins = 0; framesHeld = 0; maxQueueDepth = 0;
        return String.format(java.util.Locale.ROOT, Log.PREFIX + "chunk pacing: %d joins (mean %.2f ms), %d frames held, max queue %d", j, m / 1e6, fh, q);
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
        maxQueueDepth = 0;
        queueDepthFrame = -1L;
        joinStartNs = 0;
        divisor = 0;
        budgetNs = 0;
        backlogLimit = 0;
        guard.on = false;
    }
}

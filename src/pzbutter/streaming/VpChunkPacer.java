package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * vpChunkPacer (C-579): Viewpoint takes streamed chunks from {@code IsoChunk.loadGridSquare} through its own
 * {@code viewpoint.game.ChunkLoads}, bypassing {@link ChunkPacer}'s {@code poll} hook. Worse, {@code ChunkLoads.next}
 * lets any chunk older than 150 ms skip its time allowance: during slow driving steps (10-12 steps/s) nearly every
 * waiting chunk is older than 150 ms and drains in one frame.
 *
 * <p>This coordinates both pacers: {@link ChunkPacer#onPoll} yields whenever Viewpoint is taking chunks, and this
 * enforces a queue-scaled per-step budget (base {@link ChunkPacer#budgetNs} + 0.1 ms per waiting chunk, capped at
 * 12 ms to match Viewpoint's {@code ChunkLoads}) plus {@link FrameBudget} inside {@code ChunkLoads.next}. The first
 * chunk of every step and up to {@link #MAX_URGENT_TAKES_PER_STEP} urgent driving-corridor takes always pass; once
 * waiting chunks exceed {@link ChunkPacer}'s backlog limit, {@link FrameBudget} no longer holds intake back so the
 * queue drains steadily up to the 12 ms ceiling instead of starving during slow driving frames.
 */
@Uses({"modViewpoint", "vpChunkPacer", "frameBudgetShared"})
@On(Threads.Kind.ANY)
public final class VpChunkPacer {
    private VpChunkPacer() {}

    public static final Guard guard = Guard.auto("vpChunkPacer");
    static final long DEFAULT_BUDGET_NS = 3_000_000L;
    /** Matches Viewpoint {@code ChunkLoads.PER_WAITING} (0.1 ms per waiting chunk). */
    static final long PER_WAITING_NS = 100_000L;
    /** Matches Viewpoint {@code ChunkLoads.MOST} (12 ms ceiling per step). */
    static final long MAX_BUDGET_NS = 12_000_000L;
    /** Fallback backlog limit matching {@link ChunkPacer}'s grid-width floor. */
    static final int DEFAULT_BACKLOG_LIMIT = 16;
    /** Cap urgent-bypass takes per step so an urgent chunk beside many >150 ms overdue chunks cannot drain them all in one frame. */
    static final int MAX_URGENT_TAKES_PER_STEP = 4;
    private static final LongAdder HELD = Work.counter("vpChunkPacer");

    // Game thread only (ChunkLoads.entered/next/left run on the main thread).
    static volatile boolean vpTaking;
    static int stepTaken;
    static long stepSpentNs;
    static long lastTakeStartNs;
    static boolean stepHeld;
    static int stepWaiting;

    // Lazy handles into viewpoint.game.ChunkLoads / ChunkOrder (resolved once on first use).
    private static volatile int probe;   // 0 untried, 1 ok, -1 failed
    private static Object orderObj;
    private static MethodHandle urgentMh;

    static { WorldExit.join("vpChunkPacer", VpChunkPacer::reset); }

    /** True while Viewpoint's ChunkLoads is actively taking chunks for the current step. */
    public static boolean isVpTaking() { return vpTaking; }

    /** Scales the per-step budget with queue depth (like Viewpoint {@code ChunkLoads}), capped at {@link #MAX_BUDGET_NS}. */
    static long effectiveBudgetNs(long baseBudgetNs, int waiting) {
        long base = baseBudgetNs > 0L ? baseBudgetNs : DEFAULT_BUDGET_NS;
        if (waiting <= 0) return base;
        long max = Math.max(base, MAX_BUDGET_NS);
        long scaled = base + Math.min(waiting, 1_000_000) * PER_WAITING_NS;
        return Math.min(scaled, max);
    }

    /**
     * Pure pacing decision: allow first chunk of step and up to {@link #MAX_URGENT_TAKES_PER_STEP} urgent path takes;
     * enforce the queue-scaled time budget; and apply {@link FrameBudget} only while the queue is within the backlog limit
     * so sustained driving inflow cannot starve intake down to one chunk per frame.
     */
    static boolean shouldHold(int takenThisStep, long spentNs, long meanJoinNs, long budgetNs,
                              int waiting, int backlogLimit, boolean anyUrgent,
                              boolean arrivalBurst, boolean frameBudgetAllows) {
        if (arrivalBurst) return false;
        if (takenThisStep < 1) return false;
        if (anyUrgent && takenThisStep < MAX_URGENT_TAKES_PER_STEP) return false;
        long eff = effectiveBudgetNs(budgetNs, waiting);
        if (eff > 0L && spentNs <= 1_000_000_000L && spentNs + meanJoinNs > eff) return true;
        int limit = backlogLimit > 0 ? backlogLimit : DEFAULT_BACKLOG_LIMIT;
        if (waiting > limit) return false;
        return !frameBudgetAllows;
    }

    private static int resolveBacklogLimit() {
        int cfg = ChunkPacer.backlogLimit;
        if (cfg > 0) return cfg;
        try {
            return Math.max(zombie.iso.IsoChunkMap.chunkGridWidth, DEFAULT_BACKLOG_LIMIT);
        } catch (Throwable ignored) {
            return DEFAULT_BACKLOG_LIMIT;
        }
    }

    static void reset() {
        vpTaking = false;
        stepTaken = 0;
        stepSpentNs = 0L;
        lastTakeStartNs = 0L;
        stepHeld = false;
        stepWaiting = 0;
    }

    static void resetProbeForTest() {
        probe = 0;
        orderObj = null;
        urgentMh = null;
    }

    private static boolean resolveOrder(ClassLoader loader) {
        if (probe != 0) return probe == 1;
        try {
            Class<?> cl = loader != null
                    ? Class.forName("viewpoint.game.ChunkLoads", false, loader)
                    : AddonGate.cls("viewpoint.game.ChunkLoads");
            Class<?> co = loader != null
                    ? Class.forName("viewpoint.game.ChunkOrder", false, loader)
                    : AddonGate.cls("viewpoint.game.ChunkOrder");
            VarHandle vh = MethodHandles.privateLookupIn(cl, MethodHandles.lookup()).findStaticVarHandle(cl, "order", co);
            MethodHandle mh = MethodHandles.privateLookupIn(co, MethodHandles.lookup())
                    .findVirtual(co, "urgent", MethodType.methodType(boolean.class, int.class, int.class));
            orderObj = vh.get();
            urgentMh = mh;
            probe = orderObj != null ? 1 : -1;
            return probe == 1;
        } catch (Throwable t) {
            probe = -1;
            return false;
        }
    }

    static boolean probeOrder(ClassLoader loader) { return resolveOrder(loader); }

    private static boolean anyUrgent(int[] wx, int[] wy, int count) {
        if (wx == null || wy == null || count <= 0) return false;
        if (ChunkPacer.isAnyUrgent(wx, wy, count)) return true;
        if (!resolveOrder(null)) return false;
        Object ord = orderObj;
        MethodHandle mh = urgentMh;
        if (ord == null || mh == null) return false;
        try {
            int n = Math.min(count, Math.min(wx.length, wy.length));
            for (int i = 0; i < n; i++) {
                if ((boolean) mh.invoke(ord, wx[i], wy[i])) return true;
            }
        } catch (Throwable t) {
            probe = -1;
        }
        return false;
    }

    private static void finishPendingTake(long now) {
        long start = lastTakeStartNs;
        if (start == 0L) return;
        lastTakeStartNs = 0L;
        long dur = now - start;
        if (dur <= 0L || dur > 1_000_000_000L) return;
        stepSpentNs += dur;
        ChunkPacer.noteExternalJoin(dur, stepWaiting);
        FrameBudget.spent(FrameBudget.Lane.CHUNK_HANDOFF, dur);
    }

    public static void onEntered(boolean enabled, int waiting, long now) {
        try {
            vpTaking = enabled;
            stepTaken = 0;
            stepSpentNs = 0L;
            lastTakeStartNs = 0L;
            stepHeld = false;
            stepWaiting = waiting;
            if (enabled) ChunkPacer.noteExternalQueue(waiting);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    public static void onLeft(long now) {
        try {
            finishPendingTake(now);
            vpTaking = false;
        } catch (Throwable t) {
            vpTaking = false;
            guard.fail(t);
        }
    }

    public static boolean onNextEnter(int[] wx, int[] wy, int count, long now) {
        if (!guard.on) return false;
        try {
            finishPendingTake(now);
            long budget = ChunkPacer.budgetNs > 0L ? ChunkPacer.budgetNs : DEFAULT_BUDGET_NS;
            long mean = ChunkPacer.meanJoinNs;
            int limit = resolveBacklogLimit();
            boolean urgent = anyUrgent(wx, wy, count);
            boolean fbAllows = stepWaiting > limit || FrameBudget.take(FrameBudget.Lane.CHUNK_HANDOFF, mean);
            if (shouldHold(stepTaken, stepSpentNs, mean, budget, stepWaiting, limit, urgent, ArrivalBurst.active, fbAllows)) {
                if (!stepHeld) {
                    stepHeld = true;
                    ChunkPacer.noteExternalHold();
                }
                HELD.increment();
                return true;
            }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    public static void onNextExit(int chosenIdx, long now) {
        if (!guard.on) return;
        try {
            if (chosenIdx >= 0) {
                stepTaken++;
                lastTakeStartNs = now;
            } else {
                lastTakeStartNs = 0L;
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    @Patch(className = "viewpoint.game.ChunkLoads", methodName = "entered", strictMatch = true)
    @Uses({"modViewpoint", "streaming", "vpChunkPacer"})
    public static class Entered {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) boolean enabled, @Patch.Argument(2) int waiting,
                                 @Patch.Argument(5) long now) {
            onEntered(enabled, waiting, now);
        }
    }

    @Patch(className = "viewpoint.game.ChunkLoads", methodName = "left", strictMatch = true)
    @Uses({"modViewpoint", "streaming", "vpChunkPacer"})
    public static class Left {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) long now) {
            onLeft(now);
        }
    }

    @Patch(className = "viewpoint.game.ChunkLoads", methodName = "next", strictMatch = true)
    public static class Next {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) Object wx, @Patch.Argument(2) Object wy,
                                    @Patch.Argument(3) int count, @Patch.Argument(4) long now,
                                    @Patch.Local("held") boolean held) {
            held = onNextEnter(wx instanceof int[] a ? a : null, wy instanceof int[] b ? b : null, count, now);
            return held;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(4) long now, @Patch.Return(readOnly = false) int ret,
                                @Patch.Local("held") boolean held) {
            if (held) {
                ret = -1;
                return;
            }
            onNextExit(ret, now);
        }
    }
}

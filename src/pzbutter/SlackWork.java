package pzbutter;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

/**
 * slackWork (inspired by PZO): at a frame cap the game thread parks after its step. This runs deferred jobs from
 * registered producers in that time, one at a time, only while the job's estimated cost fits the time left before
 * the next step minus slackMarginUs. A job aged past its maxWaitFrames runs regardless of cost (one forced job a
 * frame, into a light frame or at 4x the wait). Uncapped it is inert.
 */
final class SlackWork {
    static final Guard guard = new Guard("slackWork", () -> capNs = 0);
    static { FrameEnd.join(guard, now -> frameEnd()); }
    private static final CopyOnWriteArrayList<Producer> PRODUCERS = new CopyOnWriteArrayList<>();
    private static volatile long marginNs = 700_000L;
    private static volatile long capNs;
    private static long frame;
    private static long forcedFrame = -1;
    static long jobs, forced, overruns, overrunsOver1ms, failures;
    /** Producers whose failure was already logged (log once each; the producer itself stays registered). */
    private static final java.util.Set<Producer> LOGGED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private SlackWork() {}

    interface Producer {
        boolean pending();
        long nextCostNs();
        int ageFrames();
        int maxWaitFrames();
        default boolean forceAnyFrame() { return false; }
        void runOne();
    }

    static void init() {
        FrameBudget.guard.arm();   // Plan 38 T22: the shared deadline reads this class's cap
        WorldExit.join("slackWork", SlackWork::reset).holds(PRODUCERS::size).beforeToo();
        if (!guard.arm()) return;
        marginNs = 700 * 1000L;
    }

    /** Idempotent and thread-safe. reset() (world exit) forgets every producer, so a producer calls this on every enqueue, not once. */
    static void register(Producer p) { PRODUCERS.addIfAbsent(p); }

    /** Frame limiter is not capping (or the key tripped): the scheduler must not look active. */
    static void uncapped() { capNs = 0; }

    /** True only with a cap seen by the last run. */
    static boolean active() { return capNs > 0; }
    static long capNs() { return capNs; }

    static long frame() { return frame; }

    /** Time left before the frame cap in ns (negative: past it): from the current frame's start, less the margin. Only with a cap in force. */
    static long roomNs(long nowNs) { return FrameClock.frameStartNs + capNs - nowNs - marginNs; }

    /** Once per game step (frame exit). */
    static void frameEnd() { frame++; }

    /** F-007: what the free time before the cap was used for, one line per world. */
    static String stats() {
        return "slackWork: " + jobs + " jobs in " + frame + " frames (" + forced + " forced), " + overruns + " ended past the frame's time, "
            + overrunsOver1ms + " of them by over 1 ms";
    }

    /** At world exit, before and after the game's own exit: the second time nothing is left to say. */
    static void reset() {
        if (jobs > 0) Log.say(stats());
        jobs = forced = overruns = overrunsOver1ms = 0;
        PRODUCERS.clear(); LOGGED.clear(); capNs = 0; frame = 0; forcedFrame = -1;
    }

    static void run(long deadlineNs, long capIntervalNs) { run(deadlineNs, capIntervalNs, System::nanoTime); }

    static void run(long deadlineNs, long capIntervalNs, LongSupplier clock) {
        capNs = capIntervalNs;
        if (capIntervalNs <= 0 || PRODUCERS.isEmpty()) return;
        for (int guardLoop = 0; guardLoop < 64; guardLoop++) {
            long now = clock.getAsLong();
            long left = deadlineNs - now;
            Producer pick = null;
            boolean force = false;
            for (Producer p : PRODUCERS) {
                boolean pend;
                try { pend = p.pending(); } catch (Throwable t) { fail(p, t); continue; }
                if (!pend) continue;
                long cost;
                int age, wait;
                boolean any;
                try { cost = p.nextCostNs(); age = p.ageFrames(); wait = p.maxWaitFrames(); any = p.forceAnyFrame(); }
                catch (Throwable t) { fail(p, t); continue; }
                if (cost <= left - marginNs) { pick = p; force = false; break; }
                if (pick == null && age >= wait && forcedFrame != frame && left > 0
                        && (any || left >= capIntervalNs / 2 || age >= 4L * wait)) { pick = p; force = true; }
            }
            if (pick == null) return;
            if (force) { forcedFrame = frame; forced++; }
            try { pick.runOne(); jobs++; } catch (Throwable t) { fail(pick, t); return; }
            long over = clock.getAsLong() - deadlineNs;
            if (over > 0) { overruns++; if (over > 1_000_000L) overrunsOver1ms++; return; }
        }
    }

    /** The job that threw is the producer's to discard; the producer stays. Logged once per producer; five failures trip the key. */
    private static void fail(Producer p, Throwable t) {
        failures++;
        if (LOGGED.add(p)) Log.say("slack work: " + p + " failed: " + t);
        guard.fail(t);
    }

    /** Running mean plus decaying peak of a job's cost; estimate is the larger. */
    static final class Cost {
        private double mean, peak;
        private volatile boolean seen;

        void learn(long ns) {
            if (!seen) { mean = ns; peak = ns; seen = true; return; }
            mean += (ns - mean) * 0.2;
            peak = Math.max(ns, peak * 0.9);
        }

        long estimate() { return (long) Math.max(mean, peak); }

        long mean() { return (long) mean; }

        boolean seen() { return seen; }

        void forget() { mean = peak = 0; seen = false; }
    }
}

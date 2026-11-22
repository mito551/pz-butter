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
    static final Guard guard = new Guard("slackWork");
    private static final List<Producer> PRODUCERS = new CopyOnWriteArrayList<>();
    private static volatile long marginNs = 700_000L;
    private static volatile long capNs;
    private static long frame;
    private static long forcedFrame = -1;
    static long jobs, forced, overruns, overrunsOver1ms, failures;
    private static final java.util.Set<Producer> DROPPED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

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
        if (!guard.arm()) return;
        marginNs = Settings.num("slackMarginUs", 700, 0, 5000) * 1000L;
    }

    static void register(Producer p) { if (!PRODUCERS.contains(p)) PRODUCERS.add(p); }

    /** True only with a cap seen by the last run. */
    static boolean active() { return capNs > 0; }

    static long frame() { return frame; }

    /** Once per game step (frame exit). */
    static void frameEnd() { frame++; }

    static void reset() { PRODUCERS.clear(); DROPPED.clear(); capNs = 0; frame = 0; forcedFrame = -1; }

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
                if (DROPPED.contains(p)) continue;
                boolean pend;
                try { pend = p.pending(); } catch (Throwable t) { drop(p, t); continue; }
                if (!pend) continue;
                long cost;
                int age, wait;
                boolean any;
                try { cost = p.nextCostNs(); age = p.ageFrames(); wait = p.maxWaitFrames(); any = p.forceAnyFrame(); }
                catch (Throwable t) { drop(p, t); continue; }
                if (cost <= left - marginNs) { pick = p; force = false; break; }
                if (pick == null && age >= wait && forcedFrame != frame && left > 0
                        && (any || left >= capIntervalNs / 2 || age >= 4L * wait)) { pick = p; force = true; }
            }
            if (pick == null) return;
            if (force) { forcedFrame = frame; forced++; }
            try { pick.runOne(); jobs++; } catch (Throwable t) { drop(pick, t); }
            long over = clock.getAsLong() - deadlineNs;
            if (over > 0) { overruns++; if (over > 1_000_000L) overrunsOver1ms++; return; }
        }
    }

    private static void drop(Producer p, Throwable t) {
        failures++;
        DROPPED.add(p);
        Log.say("slack work: " + p + " failed: " + t);
    }

    /** Running mean plus decaying peak of a job's cost; estimate is the larger. */
    static final class Cost {
        private double mean, peak;
        private boolean seen;

        void learn(long ns) {
            if (!seen) { mean = ns; peak = ns; seen = true; return; }
            mean += (ns - mean) * 0.2;
            peak = Math.max(ns, peak * 0.9);
        }

        long estimate() { return (long) Math.max(mean, peak); }
    }
}

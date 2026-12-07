package pzbutter;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Plan 34 S-STAGE: {@code hotsaveSlack}. The hot save of the world's other state stays one capture (unlike hotsaveStaged),
 * but at a frame cap it runs in the limiter's spare time. The save thread blocks as in stock; if no slack fits within the
 * limit it takes the task back and runs it the stock way.
 */
@On(Threads.Kind.ANY)
public final class HotSaveSlack {
    private HotSaveSlack() {}

    public static final Guard guard = new Guard("hotsaveSlack");

    private static final class Job {
        final Runnable task;
        final CountDownLatch done = new CountDownLatch(1);
        volatile Throwable thrown;
        Job(Runnable task) { this.task = task; }
    }

    /** The one job waiting for slack; whoever takes it out (scheduler, full save, save thread) owns it. */
    private static final AtomicReference<Job> waiting = new AtomicReference<>();
    static final SlackWork.Cost cost = new SlackWork.Cost();   // written on the game thread only
    static BooleanSupplier active = SlackWork::active;
    /** ponytail: capped at 2 s, not hotsaveIntervalSec: the blocked save thread also writes chunk saves. */
    static long limitMs = 2000;
    static volatile int inSlack, forced;

    static final SlackWork.Producer PRODUCER = new SlackWork.Producer() {
        @Override public boolean pending() { return waiting.get() != null; }
        @Override public long nextCostNs() { return cost.estimate(); }
        @Override public int ageFrames() { return 0; }   // never forced by the scheduler: the save thread's limit does that
        @Override public int maxWaitFrames() { return Integer.MAX_VALUE; }

        @Override public void runOne() {
            Job j = waiting.getAndSet(null);
            if (j == null) return;
            inSlack++;
            try { j.task.run(); }
            catch (Throwable t) { j.thrown = t; }
            finally { j.done.countDown(); }
        }

        @Override public String toString() { return "hotsaveSlack"; }
    };

    /** Save thread, in place of invokeOnMainThread(task). */
    static <E extends Exception> void run(Runnable stock, HotSaveStages.Invoker<E> thread) throws E {
        Runnable timed = () -> {
            long t0 = System.nanoTime();
            stock.run();
            cost.learn(System.nanoTime() - t0);
        };
        if (!guard.on || !active.getAsBoolean() || !cost.seen()) { thread.invoke(timed); return; }
        Job j = new Job(timed);
        waiting.set(j);
        SlackWork.register(PRODUCER);
        boolean interrupted = false;
        try {
            if (!j.done.await(limitMs, TimeUnit.MILLISECONDS) && waiting.compareAndSet(j, null)) {
                forced++;
                thread.invoke(timed);
                return;
            }
            j.done.await();   // finished, or the game thread is running it now
        } catch (InterruptedException e) {
            interrupted = true;
            waiting.compareAndSet(j, null);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (j.thrown != null) sneaky(j.thrown);
    }

    /** Game thread, before a full save: it writes everything the waiting task would have buffered, so the task is dropped. */
    static void drop() {
        Job j = waiting.getAndSet(null);
        if (j != null) j.done.countDown();
    }

    static String line() { return "hotsaveSlack: " + inSlack + " saves in slack, " + forced + " forced, cost ms " + Math.round(cost.estimate() / 1e5) / 10.0; }

    static void resetForTest() {
        drop();
        inSlack = forced = 0;
        cost.forget();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneaky(Throwable t) throws T { throw (T) t; }
}

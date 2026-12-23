package pzbutter;

import java.util.function.IntConsumer;

/**
 * frameThreadsAuto: handing work to the worker threads costs a wake-up and a wait, so for a small batch, or on a busy or small processor, the
 * game thread alone can be faster. For each kind of batch and each size class both ways are timed: the way in use on every call, the other one
 * for 4 calls in a row every 500. The faster one is used from then on. The result is the same either way, both are allowed by FrameBatch.
 */
@On(Threads.Kind.ANY)
public final class BatchPay {
    private BatchPay() {}

    public static final Guard guard = new Guard("frameThreadsAuto");
    static final int EVERY = 500, PROBE = 4;
    static final double MARGIN = 0.95;   // the other way must be 5 % faster: no flapping between two equal ones

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** Both ways' time per item for one kind and size of batch. Used by the thread that runs the batch; a race between two only blurs an average. */
    static final class Pay {
        final double[] ns = new double[2];   // 0 = game thread alone, 1 = workers; 0.0 = not timed yet
        int way = 1, calls;

        boolean workers() {
            int c = calls++ % EVERY;
            return (c < PROBE && calls > EVERY ? 1 - way : way) == 1;
        }

        void took(boolean workers, long nanos, int n) {
            int w = workers ? 1 : 0;
            double per = (double) nanos / n;
            // one slow call (the thread was interrupted) must not decide: it counts at most double
            ns[w] = ns[w] == 0 ? per : ns[w] + (Math.min(per, 2 * ns[w]) - ns[w]) / 8;
            if (w != way && (calls - 1) % EVERY == PROBE - 1 && ns[w] < ns[way] * MARGIN) way = w;
        }
    }

    private static final ClassValue<Pay[]> KINDS = new ClassValue<>() {
        @Override protected Pay[] computeValue(Class<?> kind) {
            Pay[] p = new Pay[16];
            for (int i = 0; i < p.length; i++) p[i] = new Pay();
            return p;
        }
    };

    static Pay of(IntConsumer task, int n) { return KINDS.get(task.getClass())[Math.min(15, 31 - Integer.numberOfLeadingZeros(Math.max(1, n)))]; }
}

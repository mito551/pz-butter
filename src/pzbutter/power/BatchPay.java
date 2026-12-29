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

    public static final Guard guard = Guard.auto("frameThreadsAuto");
    static final int EVERY = 500, PROBE = 4;
    static final double MARGIN = 0.95;   // the other way must be 5 % faster: no flapping between two equal ones

    /** Both ways' time per item for one kind and size of batch. Used by the thread that runs the batch; a race between two only blurs an average. */
    static final class Pay {
        final double[] ns = new double[2];   // 0 = game thread alone, 1 = workers; 0.0 = not timed yet
        int way = 1, calls;

        /** Packed decision for FrameBatch: bit 0 = use workers, bit 1 = measure with nanoTime(). Skips nanoTime() on ~97% of steady-state calls. */
        int decide() {
            int c = calls;
            if (c < PROBE * 2) return (way & 1) | 2;   // warm baseline samples right away
            int mod = c % EVERY;
            if (mod < PROBE) return ((1 - way) & 1) | 2;        // probe the other way
            if (mod < PROBE * 2) return (way & 1) | 2;          // refresh active way right after probe
            calls = c + 1;                                      // untimed fast path: advance immediately
            return way & 1;
        }

        /** Called only when decide() had bit 1 set and the batch actually ran (avoids dropping probes when pool was busy). */
        void finishTimed(boolean workers, long nanos, int n) {
            int c = calls++;
            int w = workers ? 1 : 0;
            double per = (double) nanos / n;
            ns[w] = ns[w] == 0 ? per : ns[w] + (Math.min(per, 2 * ns[w]) - ns[w]) / 8;
            if (w != way && c >= EVERY && (c % EVERY) == PROBE - 1 && ns[w] < ns[way] * MARGIN) way = w;
        }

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

    static Pay[] table() {
        Pay[] p = new Pay[16];
        for (int i = 0; i < p.length; i++) p[i] = new Pay();
        return p;
    }

    private static final ClassValue<Pay[]> KINDS = new ClassValue<>() {
        @Override protected Pay[] computeValue(Class<?> kind) { return table(); }
    };

    static int bucket(int n) { return Math.min(15, 31 - Integer.numberOfLeadingZeros(Math.max(1, n))); }

    static Pay of(IntConsumer task, int n) { return KINDS.get(task.getClass())[bucket(n)]; }
}

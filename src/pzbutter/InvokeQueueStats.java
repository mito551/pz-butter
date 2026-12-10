package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;

/**
 * C-271 devInvokeQueueStats: how long are the game's invoke queues when a flush starts? SPEC invokeQueueFrontPop only pays if a flush drains
 * many items one {@code ArrayList.remove(0)} at a time, and its own text says to measure the queue length in a load first. The flush entry
 * hooks (main thread: {@link DeliveryPatches.MainFlush}, render thread: {@link DeliveryPatches#onRenderFlush}) call {@link #sample}, which reads
 * the size of the incoming queue (the batch the flush is about to move into the draining list). Each thread writes only its own slot.
 * Diagnostic only: never throws, off unless the key is on.
 */
public final class InvokeQueueStats {
    private InvokeQueueStats() {}

    public static final int MAIN = 0, RENDER = 1;
    static final int BIG = 32;
    static volatile boolean on;
    private static final VarHandle[] Q = new VarHandle[2];
    private static final boolean[] bound = new boolean[2];
    private static final long[] flushes = new long[2], nonEmpty = new long[2], sum = new long[2], max = new long[2], big = new long[2];

    static void init() { on = Settings.flag("devInvokeQueueStats"); }

    public static void sample(int w) {
        if (!on) return;
        try {
            if (!bound[w]) {
                bound[w] = true;
                Q[w] = w == MAIN ? Game.staticField(zombie.MainThread.class, "invokeOnMainQueue", ArrayList.class)
                                 : Game.staticField(zombie.core.opengl.RenderThread.class, "invokeOnRenderQueue", ArrayList.class);
            }
            VarHandle h = Q[w];
            if (h == null) return;
            record(w, ((ArrayList<?>) h.get()).size());   // unsynchronized size read: a diagnostic, a stale value is fine
        } catch (Throwable t) { on = false; }
    }

    static void record(int w, int n) {
        flushes[w]++;
        if (n <= 0) return;
        nonEmpty[w]++;
        sum[w] += n;
        if (n > max[w]) max[w] = n;
        if (n >= BIG) big[w]++;
    }

    static String line(int w) {
        long ne = nonEmpty[w];
        return (w == MAIN ? "main" : "render") + " " + flushes[w] + " flushes, " + ne + " non-empty, max " + max[w]
            + ", mean of non-empty " + (ne == 0 ? "0" : String.format("%.1f", sum[w] / (double) ne)) + ", " + big[w] + " of " + BIG + "+";
    }

    /** Never throws. One line at the end of a scene. */
    static void report() {
        try {
            if (!on || flushes[MAIN] + flushes[RENDER] == 0) return;
            Log.say("invokeQueueStats: " + line(MAIN) + "; " + line(RENDER));
        } catch (Throwable t) { /* diagnostic */ }
    }

    static void resetForTest() {
        on = false;
        for (int i = 0; i < 2; i++) { bound[i] = false; Q[i] = null; flushes[i] = nonEmpty[i] = sum[i] = max[i] = big[i] = 0; }
    }
}

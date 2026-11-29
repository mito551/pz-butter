package pzbutter;

import java.util.Arrays;

/**
 * reflexSleep's controller (Plan 33 F4): how much later the game thread starts a frame. Each frame gives its slack (how long
 * finished work sat waiting) and its free idle (how long the game thread waited anyway). Every {@value #EVERY} frames the sleep
 * moves so that the 10th percentile of the last {@value #WINDOW} slacks sits at {@value #TARGET_NS} ns. It grows by at most the
 * 10th percentile of the free idle and never passes 0.8 of the interval. When even that slack is a whole interval or more
 * (the queue is full under vsync), one extra interval is slept once, to drain it.
 * ponytail: one thread (the game thread) calls this.
 */
final class SleepLoop {
    static final int WINDOW = 64, EVERY = 16;
    static final long TARGET_NS = 500_000;

    private final long[] slack = new long[WINDOW], idle = new long[WINDOW], sorted = new long[WINDOW];
    private int frames;
    private long sleepNs, drainNs;
    private boolean drained;

    long sleepNs() { return sleepNs; }

    void frame(long slackNs, long idleNs, long intervalNs) {
        slack[frames % WINDOW] = slackNs;
        idle[frames % WINDOW] = idleNs;
        if (++frames < WINDOW || frames % EVERY != 0) return;
        long s = p10(slack);
        if (s < intervalNs) drained = false;
        else if (!drained) {
            drained = true;
            drainNs = intervalNs;
            return;   // the sleep itself waits for the window the drain leaves behind
        }
        long free = p10(idle), move = s - TARGET_NS;
        if (free == 0) { sleepNs /= 2; return; }   // the load went up: slack only winds down 0.5 ms a step, so cut instead
        if (move > 0) move = Math.min(move, free);
        sleepNs = Math.max(0, Math.min(sleepNs + move, intervalNs * 8 / 10));
    }

    /** The one-off drain, then nothing. */
    long takeDrainNs() {
        long d = drainNs;
        drainNs = 0;
        return d;
    }

    private long p10(long[] values) {
        System.arraycopy(values, 0, sorted, 0, WINDOW);
        Arrays.sort(sorted);
        return sorted[WINDOW / 10];
    }
}

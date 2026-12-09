package pzbutter;

/**
 * Input timing (SPEC 3.8). The render thread polls keyboard and mouse once after each hand-off (first poll wins),
 * and GLFW's key state only changes when events are pumped, after each swap; the game reads that state at the
 * end of its next frame.
 * inputLatch: while the render thread is idle (waiting for a frame or holding a swap), the game thread asks it for a
 * fresh pump and re-poll before swapping the input caches and waits for it, bounded; a drawing render thread is not asked.
 * keyboardFresh: GameKeyboard.update swaps first and reads the new state, as the mouse already does.
 * frameStartGate: a frame starts only once the render thread has taken the previous frame (the game's ready slot is empty), bounded by one period.
 */
final class InputLatch {
    static final Guard guard = new Guard("input latch");
    static final long WAIT_MAX_NS = 2_000_000L;
    static volatile boolean latch, fresh, gate;
    static volatile boolean renderIdle;   // the render thread is waiting for a frame or holding a swap: it can serve a poll

    private static volatile long requested, served;
    private static long requestedForFrame = -1;
    static final Parker waitServed = new Parker();   // the game thread waits here for a served request
    static final Parker waitShown = new Parker();    // the game thread waits here for the previous frame's swap

    private static final Object[] polled = new Object[4];
    private static final long[] pollNs = new long[4];
    private static int next;

    private InputLatch() {}

    static void init() {
        latch = Settings.flag("inputLatch");
        fresh = Settings.flag("keyboardFresh");
        gate = Settings.flag("frameStartGate");
        guard.on = latch || fresh || gate || Settings.enabled && Settings.frameLog;   // frameLog alone: measure the input age
    }

    /** held[i] |= now[i]: a key or button seen down since the swap stays down until the next swap. */
    static void mergeDown(boolean[] held, boolean[] now) {
        if (held == null || now == null) return;
        for (int i = Math.min(held.length, now.length) - 1; i >= 0; i--) held[i] |= now[i];
    }

    /** Wheel steps since the swap add up. */
    static int mergeWheel(int held, int now) { return held + now; }

    /** A re-poll only when asked for and the state already had its first poll since the swap. */
    static boolean shouldRepoll(boolean polledSinceSwap, boolean requested) { return polledSinceSwap && requested; }

    /** Render thread: a state was polled at t. */
    static void notePoll(Object state, long t) {
        int i = find(state);
        if (i < 0) { i = next; next = (next + 1) % polled.length; polled[i] = state; }
        pollNs[i] = t;
    }

    /** The age at frameStart of the input in state; 0 when its poll time is unknown. */
    static long ageAt(Object state, long frameStart) { return ageFrom(pollTimeOf(state), frameStart); }

    /** When state was last polled, or -1. Take it when the game reads the state: the object is reused. */
    static long pollTimeOf(Object state) {
        int i = find(state);
        return i < 0 ? -1 : pollNs[i];
    }

    static long ageFrom(long pollNs, long frameStart) { return pollNs < 0 ? 0 : Math.max(0, frameStart - pollNs); }

    private static int find(Object s) {
        if (s == null) return -1;
        for (int i = 0; i < polled.length; i++) if (polled[i] == s) return i;
        return -1;
    }

    /** ns to wait at the start of a frame while the game's ready slot is still full; never past one period after the previous frame started. */
    static long gateWaitNs(long now, boolean readySlotTaken, long prevFrameStartNs, long periodNs) {
        if (!readySlotTaken) return 0;
        return Math.max(0, prevFrameStartNs + periodNs - now);
    }

    /** Render thread: idle (can serve a request) or drawing. Leaving idle ends the game thread's wait. */
    static void renderIdle(boolean idle) {
        renderIdle = idle;
        if (!idle) waitServed.wake();
    }

    /** Game thread: ask only an idle render thread. */
    static boolean wantPoll(long frameNo) { return renderIdle && request(frameNo); }

    /** Game thread: ask for a fresh poll once per frame. True when this call made the request. */
    static boolean request(long frameNo) {
        if (requestedForFrame == frameNo) return false;
        requestedForFrame = frameNo;
        requested++;
        return true;
    }

    /** The longest the game thread waits for a fresh poll: an eighth of a frame, at most 2 ms (0.5 ms uncapped). */
    static long waitBoundNs(long periodNs) { return periodNs <= 0 ? 500_000L : Math.min(WAIT_MAX_NS, periodNs / 8); }

    static final long SPIN_MAX_NS = 1_500_000L, SPIN_START_NS = 200_000L;
    static long spinNs = SPIN_START_NS;   // game thread: the learned p90 of how long a requested poll takes to be served
    static long parks;

    /** A running 90th percentile: up nine steps for every one down, so it settles where one sample in ten is above it. */
    static long p90Step(long estimate, long sample) {
        long step = Math.max(2_000L, estimate / 64);
        long next = sample > estimate ? estimate + step * 9 / 10 : estimate - step / 10;
        return Math.max(0, Math.min(SPIN_MAX_NS, next));
    }

    /**
     * Game thread: wait (at most maxNs) until the render thread has served the request. Spins for the usual service time first: a park
     * and wake-up costs about as much again, notably under Proton.
     */
    static void awaitServed(long maxNs) {
        long start = System.nanoTime(), deadline = start + maxNs, spinUntil = start + Math.min(spinNs, maxNs);
        long want = requested;
        while (served < want && renderIdle && System.nanoTime() < spinUntil) Thread.onSpinWait();
        while (served < want && renderIdle) {
            long left = deadline - System.nanoTime();
            if (left <= 0) break;
            parks++;
            waitServed.park(left);
        }
        long end = System.nanoTime();
        waits++; waitNs += end - start;
        if (served >= want) { servedN++; spinNs = p90Step(spinNs, end - start); }
        else if (renderIdle) { timedOut++; spinNs = p90Step(spinNs, maxNs); }   // not served in time: it takes at least that long
        else leftBusy++;                                                         // the render thread started drawing: the wait ended at once
    }

    /** Game thread only: what the waits cost (the C-030 measurement). */
    static long waits, servedN, timedOut, leftBusy, waitNs;
    private static boolean reportedEmpty;

    /** World exit, game thread: one log line, then the counters restart. */
    static void report() {
        if (waits == 0) {   // a run that ends at scene end (the harness quits before the world-exit report) still gets its answer (R-196)
            if (reportedEmpty || !pzbutter.Settings.flag("inputLatch")) return;
            reportedEmpty = true;
            Log.say("inputLatch: 0 waits");
            return;
        }
        Log.say("inputLatch: " + waits + " waits, " + servedN + " served, " + leftBusy + " ended by the render thread drawing, " + timedOut
            + " timed out, mean " + (waitNs / waits / 1000) + " us, total " + (waitNs / 1_000_000) + " ms, parks " + parks + ", spin " + (spinNs / 1000) + " us");
        waits = servedN = timedOut = leftBusy = waitNs = parks = 0;
    }

    /** Render thread: is a request waiting? */
    static boolean pending() { return served < requested; }

    /** Render thread: the request is done. */
    static void markServed() {
        served = requested;
        waitServed.wake();
    }
}

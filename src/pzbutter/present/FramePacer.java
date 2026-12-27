package pzbutter;

/**
 * Unified frame-delivery pacing & park-wake protocol (SPEC 3.8, 3.12): collapses limiterSleep, renderIdleWait,
 * inputLatch / keyboardFresh / frameStartGate, presentPacing (SwapHold), and reflexSleep into one module so the
 * game-thread / render-thread idle, park, wake, and input-poll handoffs share one owner and pass the input-poll
 * adapter directly (no Features.java global callback wiring).
 */
final class FramePacer {
    private FramePacer() {}

    // ---- Guards & constants ----

    static final Guard limiterGuard = new Guard("limiterSleep");
    static final Guard renderIdleGuard = new Guard("renderIdleWait");
    static final Guard inputGuard = new Guard("input latch");
    static final Guard swapHoldGuard = new Guard("presentPacing");
    static final Guard reflexSleepGuard = new Guard("reflexSleep");

    static final long LIMITER_SPIN_NS = 200_000L;
    static final long LIMITER_MAX_NS = Parker.MAX_NS;
    static final long RENDER_IDLE_WAIT_NS = 1_000_000L;
    static final long INPUT_WAIT_MAX_NS = 2_000_000L;
    static final long INPUT_SPIN_MAX_NS = 1_500_000L, INPUT_SPIN_START_NS = 200_000L;
    static final long SWAP_SPIN_NS = 200_000L;

    // ---- Parkers ----

    private static final Parker limiterParker = new Parker();
    private static final Parker renderIdleParker = new Parker();
    private static final Parker swapHoldParker = new Parker();
    private static final Parker waitServedParker = new Parker();
    private static final Parker waitShownParker = new Parker();

    // ---- Input latch & gate state ----

    static volatile boolean latch, fresh, gate;
    static volatile boolean renderIdle;
    private static volatile long requested, served;
    private static long requestedForFrame = -1;
    private static final Object[] polled = new Object[4];
    private static final long[] pollNs = new long[4];
    private static int pollNext;
    static long spinNs = INPUT_SPIN_START_NS;
    static long parks, waits, servedN, timedOut, leftBusy, waitNs;
    private static boolean reportedEmpty;

    // ---- SwapHold (presentPacing) state ----

    record SwapConfig(int maxPct, int marginPct) {}
    static volatile String pacing = "off";
    static SwapConfig swapConfig = new SwapConfig(100, 0);
    static final SwapLearner swapLearner = new SwapLearner(swapConfig);
    private static GpuReady gpuReady;
    private static Boolean swapTimerQueries;

    // ---- ReflexSleep state ----

    static volatile long lastSlackNs, driverQueueNs;
    private static long swapFloorNs = Long.MAX_VALUE;
    static final SleepLoop sleepLoop = new SleepLoop();
    private static long takenForFrame = -1, idleFrame = -1, idleNs;
    private static GpuReady reflexIssued;
    private static Boolean reflexTimerQueries;

    static void init() {
        limiterGuard.arm();
        renderIdleGuard.arm();

        latch = Settings.flag("inputLatch");
        fresh = Settings.flag("keyboardFresh");
        gate = Settings.flag("frameStartGate");
        inputGuard.on = latch || fresh || gate || Settings.enabled && Settings.frameLog;

        pacing = Settings.mode("presentPacing");
        swapConfig = new SwapConfig(100, 0);
        swapLearner.config = swapConfig;
        swapHoldGuard.on = pacing.equals("on") || pacing.equals("auto");
        if (swapHoldGuard.on) { FrameStamps.guard.on = true; PresentLog.guard.on = true; }

        reflexSleepGuard.arm();
        if (reflexSleepGuard.on) { PresentLog.guard.on = true; FrameStamps.guard.on = true; }
    }

    // ---- LimiterSleep & RenderIdle ----

    static boolean limiterActive(boolean uncapped, int lockFps) { return !uncapped && lockFps > 0; }

    static long limiterSleepNanos(long now, long currentTime, long accumulator, long periodNs, long spinNs) {
        if (now < currentTime) return 0;
        long s = periodNs - accumulator - (now - currentTime) - spinNs;
        return s <= 0 ? 0 : Math.min(s, LIMITER_MAX_NS);
    }

    static void parkLimiter(long ns) { limiterParker.park(ns); }
    static void wakeLimiter() { limiterParker.wake(); }

    static void parkRenderIdle(long ns) { renderIdleParker.park(ns); }
    static void wakeRenderIdle() { renderIdleParker.wake(); }

    static void parkGate(long ns) { waitShownParker.park(ns); }
    static void wakeShown() { waitShownParker.wake(); }

    // ---- InputLatch ----

    static void mergeDown(boolean[] held, boolean[] now) {
        if (held == null || now == null) return;
        for (int i = 0, n = Math.min(held.length, now.length); i < n; i++) held[i] |= now[i];
    }

    static int mergeWheel(int held, int now) { return held + now; }

    static boolean shouldRepoll(boolean polledSinceSwap, boolean req) { return polledSinceSwap && req; }

    static void notePoll(Object state, long t) {
        int i = findPolled(state);
        if (i < 0) { i = pollNext; pollNext = (pollNext + 1) % polled.length; polled[i] = state; }
        pollNs[i] = t;
    }

    static long ageAt(Object state, long frameStart) { return ageFrom(pollTimeOf(state), frameStart); }

    static long pollTimeOf(Object state) {
        int i = findPolled(state);
        return i < 0 ? -1 : pollNs[i];
    }

    static long ageFrom(long pNs, long frameStart) { return pNs < 0 ? 0 : Math.max(0, frameStart - pNs); }

    private static int findPolled(Object s) {
        if (s == null) return -1;
        for (int i = 0; i < polled.length; i++) if (polled[i] == s) return i;
        return -1;
    }

    static long gateWaitNs(long now, boolean readySlotTaken, long prevFrameStartNs, long periodNs) {
        if (!readySlotTaken) return 0;
        return Math.max(0, prevFrameStartNs + periodNs - now);
    }

    /** Render thread: idle (can serve a poll request) or drawing. Leaving idle ends the game thread's wait. */
    static void renderIdle(boolean idle) {
        renderIdle = idle;
        if (!idle) waitServedParker.wake();
    }

    /** Game thread: ask only an idle render thread, once per frame. */
    static boolean wantPoll(long frameNo) { return renderIdle && requestPoll(frameNo); }

    static boolean requestPoll(long frameNo) {
        if (requestedForFrame == frameNo) return false;
        requestedForFrame = frameNo;
        requested++;
        return true;
    }

    static long waitBoundNs(long periodNs) { return periodNs <= 0 ? 500_000L : Math.min(INPUT_WAIT_MAX_NS, periodNs / 8); }

    /** A running 90th percentile: up nine steps for every one down, settling where one sample in ten is above it. */
    static long p90Step(long estimate, long sample) {
        long step = Math.max(2_000L, estimate / 64);
        long next = sample > estimate ? estimate + step * 9 / 10 : estimate - step / 10;
        return Math.max(0, Math.min(INPUT_SPIN_MAX_NS, next));
    }

    static void awaitServed(long maxNs) {
        long start = System.nanoTime(), deadline = start + maxNs, spinUntil = start + Math.min(spinNs, maxNs);
        long want = requested;
        spin:
        while (served < want && renderIdle && System.nanoTime() < spinUntil) {
            for (int i = 0; i < 16; i++) {
                Thread.onSpinWait();
                if (served >= want || !renderIdle) break spin;
            }
        }
        while (served < want && renderIdle) {
            long left = deadline - System.nanoTime();
            if (left <= 0) break;
            parks++;
            waitServedParker.park(left);
        }
        long end = System.nanoTime();
        waits++; waitNs += end - start;
        if (served >= want) { servedN++; spinNs = p90Step(spinNs, end - start); }
        else if (renderIdle) { timedOut++; spinNs = p90Step(spinNs, maxNs); }
        else leftBusy++;
    }

    static void reportInputLatch() {
        if (waits == 0) {
            if (reportedEmpty || !Settings.flag("inputLatch")) return;
            reportedEmpty = true;
            Log.say("inputLatch: 0 waits");
            return;
        }
        Log.say("inputLatch: " + waits + " waits, " + servedN + " served, " + leftBusy + " ended by the render thread drawing, " + timedOut
            + " timed out, mean " + (waitNs / waits / 1000) + " us, total " + (waitNs / 1_000_000) + " ms, parks " + parks + ", spin " + (spinNs / 1000) + " us");
        waits = servedN = timedOut = leftBusy = waitNs = parks = 0;
    }

    static boolean pending() { return served < requested; }

    static void markServed() {
        served = requested;
        waitServedParker.wake();
    }

    static void wakeSwapHold() { swapHoldParker.wake(); }

    // ---- SwapHold (presentPacing) ----

    static boolean holding() {
        return pacing.equals("on") || pacing.equals("auto") && Boolean.TRUE.equals(DisplayPolicy.vrrActive());
    }

    static long holdNs(long periodNs, int capFps, long learnedNs, SwapConfig c) {
        if (capFps <= 0 || periodNs <= 0) return 0;
        return Math.min(periodNs * c.maxPct() / 100, learnedNs);
    }

    static long waitNs(long now, long frameStartNs, long holdNs) { return Math.max(0, frameStartNs + holdNs - now); }

    static long holdWaitNs(long now, long start, long periodNs, int cap, SwapLearner l, SwapConfig c) {
        return holdWaitNs(now, start, periodNs, cap, l, c, now - start);
    }

    static long holdWaitNs(long now, long start, long periodNs, int cap, SwapLearner l, SwapConfig c, long readyNs) {
        long hold = holdNs(periodNs, cap, l.holdNs(), c);
        if (readyNs >= 0) l.observe(readyNs, periodNs);
        return waitNs(now, start, hold);
    }

    static long readySample(long start, long now) {
        if (swapTimerQueries == null) swapTimerQueries = GpuTimer.q.capable();
        if (!swapTimerQueries) return now - start;
        if (gpuReady == null)
            gpuReady = new GpuReady(GpuTimer.q, () -> org.lwjgl.opengl.GL32.glGetInteger64(0x8E28));
        return gpuReady.frame(start, now);
    }

    /**
     * Park in a loop serving pending input requests via {@code serveInput} (when inputLatch is on), then spin the
     * last 0.2 ms until {@code ns} have passed. Marks the render thread idle for the duration of the wait.
     */
    static void waitPrecise(long ns, Runnable serveInput) {
        boolean was = renderIdle;
        renderIdle(true);
        try { waitPrecise0(ns, serveInput); } finally { renderIdle(was); }
    }

    private static void waitPrecise0(long ns, Runnable serveInput) {
        long deadline = System.nanoTime() + Math.min(ns, Parker.MAX_NS);
        for (;;) {
            if (latch && serveInput != null && pending()) serveInput.run();
            long left = deadline - System.nanoTime();
            if (left <= SWAP_SPIN_NS) break;
            swapHoldParker.park(left - SWAP_SPIN_NS);
        }
        while (System.nanoTime() < deadline) Thread.onSpinWait();
    }

    static final class GpuReady {
        static final int RING = 4, LAG = 3;
        private final GpuTimer.Queries q;
        private final java.util.function.LongSupplier gpuNow;
        private final long[] starts = new long[RING];
        private int[] ids;
        private long frames;

        GpuReady(GpuTimer.Queries q, java.util.function.LongSupplier gpuNow) { this.q = q; this.gpuNow = gpuNow; }

        long frame(long startNs, long nowNs) {
            if (ids == null) ids = q.gen(RING);
            long ready = -1;
            if (frames >= LAG) {
                int old = (int) ((frames - LAG) % RING);
                if (q.available(ids[old])) ready = Math.max(0, q.value(ids[old]) + (nowNs - gpuNow.getAsLong()) - starts[old]);
            }
            int s = (int) (frames++ % RING);
            q.stamp(ids[s]);
            starts[s] = startNs;
            return ready;
        }
    }

    static final class SwapLearner {
        static final int WINDOW = 120, EVERY = 15, FIRST = 30;
        static final long SLACK_NS = 200_000L;
        SwapConfig config;
        private long hold;
        private final long[] ring = new long[WINDOW];
        private final long[] top = new long[8];   // descending top-k buffer (k = n - n*95/100 <= 6)
        private long frames, period;

        SwapLearner(SwapConfig c) { config = c; }

        long holdNs() { return hold; }

        void observe(long readyNs, long periodNs) {
            if (periodNs <= 0) return;
            if (periodNs != period) { period = periodNs; frames = 0; hold = 0; }
            ring[(int) (frames++ % WINDOW)] = readyNs;
            if (frames < FIRST || frames % EVERY != 0) return;
            int n = (int) Math.min(frames, WINDOW);
            int k = n - (n * 95 / 100);   // 2..6: k-th largest equals sorted[n * 95 / 100]
            long[] t = top;
            for (int i = 0; i < k; i++) t[i] = Long.MIN_VALUE;
            long minTop = Long.MIN_VALUE;
            long[] r = ring;
            for (int i = 0; i < n; i++) {
                long v = r[i];
                if (v > minTop) {
                    int j = k - 1;
                    while (j > 0 && v > t[j - 1]) {
                        t[j] = t[j - 1];
                        j--;
                    }
                    t[j] = v;
                    minTop = t[k - 1];
                }
            }
            SwapConfig c = config;
            hold = Math.max(0, Math.min(periodNs * c.maxPct() / 100, minTop + SLACK_NS + periodNs * c.marginPct() / 100));
        }
    }

    // ---- ReflexSleep ----

    static long ewma(long prev, long sample) { return prev + (sample - prev) / 8; }

    static long floor(long floorNs, long swapNs) { return swapNs <= floorNs ? swapNs : floorNs + ((swapNs - floorNs) >> 12); }

    static void onSwap(long swapNs) {
        swapFloorNs = floor(swapFloorNs, swapNs);
        lastSlackNs = swapNs - swapFloorNs;
    }

    static long slackNs() { return lastSlackNs + FrameStamps.renderQueueNs + driverQueueNs; }

    static void onIssue() {
        if (reflexTimerQueries == null) reflexTimerQueries = GpuTimer.q.capable();
        if (!reflexTimerQueries) return;
        if (reflexIssued == null)
            reflexIssued = new GpuReady(GpuTimer.q, () -> org.lwjgl.opengl.GL32.glGetInteger64(0x8E28));
        onIssue(System.nanoTime(), reflexIssued);
    }

    static void onIssue(long nowNs, GpuReady r) {
        long queued = r.frame(nowNs, nowNs);
        if (queued >= 0) driverQueueNs = queued;
    }

    /** Game thread, from the limiter check: collects the frame's idle and returns the extra Reflex sleep when the frame is due. */
    static long takeReflex(long sleepLeftNs, long intervalNs) {
        long frame = FrameClock.frameNo;
        if (sleepLeftNs > 0) {
            if (idleFrame != frame) { idleFrame = frame; idleNs = 0; }
            idleNs = Math.max(idleNs, sleepLeftNs);
            return 0;
        }
        if (takenForFrame == frame) return 0;
        takenForFrame = frame;
        long idle = idleFrame == frame ? idleNs : 0;
        sleepLoop.frame(slackNs(), idle, intervalNs);
        return Math.min(sleepLoop.sleepNs(), idle) + sleepLoop.takeDrainNs();
    }
}

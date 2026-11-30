package pzbutter;

/**
 * presentPacing (SPEC 3.12, low-lag form): each frame's swap is held until a steady time after the game moment
 * it shows (its frameStep start), so frames reach the screen at an even offset. The hold is the 95th percentile of
 * the last 120 frames' readiness (+ presentPacingMarginPct of a frame), at most presentPacingMaxPct of a frame: only
 * frames that come unusually early wait, a late frame is never delayed, and one late frame doesn't raise the hold.
 * "Ready" is the GPU finishing the frame ({@link GpuReady}); without timer queries it is the render thread reaching the swap.
 * (SPEC's frameQueue, a fixed 2.6-frame hold, is left out: it trades input lag for smoothness.)
 */
final class SwapHold {
    static final Guard guard = new Guard("presentPacing");
    static volatile String pacing = "off";
    static Config config = new Config(100, 0);
    static final Learner learner = new Learner(config);
    static final long SPIN_NS = 200_000L;
    private static final Parker parker = new Parker();

    private SwapHold() {}

    record Config(int maxPct, int marginPct) {}

    static void init() {
        pacing = Settings.mode("presentPacing");
        config = new Config(Settings.num("presentPacingMaxPct", 100, 0, 100), Settings.num("presentPacingMarginPct", 0, 0, 100));
        learner.config = config;
        guard.on = pacing.equals("on") || pacing.equals("auto");   // clock holds no frame: FrameGrid paces the clock
        if (guard.on) { FrameStamps.guard.on = true; PresentLog.guard.on = true; }
    }

    /** Hold this frame? presentPacing=auto follows VRR, which is only known once the window is up. */
    static boolean holding() {
        return pacing.equals("on") || pacing.equals("auto") && Boolean.TRUE.equals(Vrr.active());
    }

    /** The hold for a frame: none uncapped, else the learned value up to maxPct of a frame. */
    static long holdNs(long periodNs, int capFps, long learnedNs, Config c) {
        if (capFps <= 0 || periodNs <= 0) return 0;
        return Math.min(periodNs * c.maxPct() / 100, learnedNs);
    }

    /** ns to wait before swapping; 0 when the frame is already past its hold. */
    static long waitNs(long now, long frameStartNs, long holdNs) { return Math.max(0, frameStartNs + holdNs - now); }

    /** The wait for this frame's swap, from the hold as it stood before this frame is learned from. */
    static long holdWaitNs(long now, long start, long periodNs, int cap, Learner l, Config c) {
        return holdWaitNs(now, start, periodNs, cap, l, c, now - start);
    }

    /** As above with the readiness sample given; negative: none this frame, nothing is learned. */
    static long holdWaitNs(long now, long start, long periodNs, int cap, Learner l, Config c, long readyNs) {
        long hold = holdNs(periodNs, cap, l.holdNs(), c);
        if (readyNs >= 0) l.observe(readyNs, periodNs);
        return waitNs(now, start, hold);
    }

    private static GpuReady gpuReady;   // render thread
    private static Boolean timerQueries;

    /** This frame's readiness sample: the GPU's, or the CPU's own arrival at the swap without timer queries. Render thread only. */
    static long readySample(long start, long now) {
        if (timerQueries == null) timerQueries = GpuTimer.q.capable();
        if (!timerQueries) return now - start;
        if (gpuReady == null)
            gpuReady = new GpuReady(GpuTimer.q, () -> org.lwjgl.opengl.GL32.glGetInteger64(0x8E28));   // GL_TIMESTAMP
        return gpuReady.frame(start, now);
    }

    /**
     * One GL_TIMESTAMP query per held frame in a ring of {@value #RING}; the frame {@value #LAG} back is read when its result is
     * there, never waiting, and moved onto nanoTime with the offset between the two clocks as they stand now. Render thread only.
     */
    static final class GpuReady {
        static final int RING = 4, LAG = 3;
        private final GpuTimer.Queries q;
        private final java.util.function.LongSupplier gpuNow;
        private final long[] starts = new long[RING];
        private int[] ids;
        private long frames;

        GpuReady(GpuTimer.Queries q, java.util.function.LongSupplier gpuNow) { this.q = q; this.gpuNow = gpuNow; }

        /** Stamps this frame; returns how long after its start the frame {@value #LAG} back was finished, or -1. */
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

    static volatile Runnable serveDuringWait;   // serves a pending input request (inputLatch) from inside the hold

    /** A thread that asked for a fresh input poll wakes the hold so it can be served at once. */
    static void wakeForRequest() { parker.wake(); }

    /** Park (in a loop, serving input requests), then spin the last 0.2 ms, until ns have passed. */
    static void waitPrecise(long ns) {
        boolean was = InputLatch.renderIdle;
        InputLatch.renderIdle(true);
        try { waitPrecise0(ns); } finally { InputLatch.renderIdle(was); }
    }

    private static void waitPrecise0(long ns) {
        long deadline = System.nanoTime() + Math.min(ns, Parker.MAX_NS);
        for (;;) {
            Runnable r = serveDuringWait;
            if (r != null && InputLatch.pending()) r.run();
            long left = deadline - System.nanoTime();
            if (left <= SPIN_NS) break;
            parker.park(left - SPIN_NS);
        }
        while (System.nanoTime() < deadline) Thread.onSpinWait();
    }

    /**
     * Learns how long after its start a frame is ready to swap (Plan 33 F1): every {@value #EVERY} frames the hold becomes the
     * 95th percentile of the last {@value #WINDOW} frames' readiness plus {@value #SLACK_NS} ns and the margin, capped at maxPct
     * of a frame. No hold before {@value #FIRST} frames: with fewer, one late frame would be the percentile. Render thread only.
     */
    static final class Learner {
        static final int WINDOW = 120, EVERY = 15, FIRST = 30;
        static final long SLACK_NS = 200_000L;
        Config config;
        private long hold;
        private final long[] ring = new long[WINDOW], sorted = new long[WINDOW];
        private long frames, period;

        Learner(Config c) { config = c; }

        long holdNs() { return hold; }

        void observe(long readyNs, long periodNs) {
            if (periodNs <= 0) return;
            if (periodNs != period) { period = periodNs; frames = 0; hold = 0; }   // another cap: the old frames say nothing
            ring[(int) (frames++ % WINDOW)] = readyNs;
            if (frames < FIRST || frames % EVERY != 0) return;
            int n = (int) Math.min(frames, WINDOW);
            System.arraycopy(ring, 0, sorted, 0, n);
            java.util.Arrays.sort(sorted, 0, n);
            Config c = config;
            hold = Math.max(0, Math.min(periodNs * c.maxPct() / 100, sorted[n * 95 / 100] + SLACK_NS + periodNs * c.marginPct() / 100));
        }
    }
}

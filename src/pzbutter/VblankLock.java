package pzbutter;

/**
 * vblankLock (SPEC 3.8): with vsync on X11 + NVIDIA, the render thread calls glXDelayBeforeSwapNV before each swap,
 * waiting until the swap time plus 0.5 ms before vblank, so the swap lands just before it and frames
 * stay locked to the display's beat. Plan 33 F5: the swap time is the 95th percentile of the last 120 swaps (a smoothed mean until 20 are seen),
 * and under Proton (GLFW's Win32 platform) wglDelayBeforeSwapNV is used, which Wine builds on the GLX extension. Off (one log line) on any
 * other platform or driver. Not built: moving the delay to before the render thread releases the game frame (needs the release point
 * read from the frame loop in game).
 */
final class VblankLock {
    static final Guard guard = new Guard("vblankLock");
    static final long MARGIN_NS = 500_000L;
    static volatile long smoothedSwapNs;

    private VblankLock() {}

    static void init() {
        guard.arm();
        if (guard.on) PresentLog.guard.on = true;
    }

    static boolean available(boolean hasExtension, int platform, int x11Platform) { return hasExtension && platform == x11Platform; }

    /** The same with the Win32 platform (Proton): either one's own extension is enough. */
    static boolean available(boolean hasExtension, int platform, int x11Platform, int win32Platform) {
        return hasExtension && (platform == x11Platform || platform == win32Platform);
    }

    /** The newest 120 swap durations; the wait uses their 95th percentile once 20 are in. */
    static final class Learner {
        static final int SIZE = 128, WINDOW = 120, MIN = 20;
        private final long[] ring = new long[SIZE];
        private long count;

        /** Adds a swap time and answers the one to wait for: the p95 once enough are seen, else the smoothed value given. */
        long add(long swapNs, long smoothedNs) {
            ring[(int) (count++ & (SIZE - 1))] = swapNs;
            if (count < MIN) return smoothedNs;
            int n = (int) Math.min(count, WINDOW);
            long[] a = new long[n];
            for (int i = 0; i < n; i++) a[i] = ring[(int) ((count - 1 - i) & (SIZE - 1))];
            java.util.Arrays.sort(a);
            return a[(int) Math.ceil(0.95 * n) - 1];
        }

        void reset() { count = 0; }
    }

    static final Learner learner = new Learner();

    static float seconds(long smoothedSwapNs) { return (smoothedSwapNs + MARGIN_NS) / 1e9f; }
}

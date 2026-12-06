package pzbutter;


/** One snapshot of {@link FrameFeed}'s last window for the Viewpoint units. */
public final class VpFeed {
    public static final int BALANCED = 0, GPU = 1, MAIN = 2, RCPU = 3;   // same values as FrameFeed

    public record Window(long atMs, double budgetMs, double p50Ms, double p90Ms, double p99Ms, double maxMs,
                         double mainMs, double gpuMs, double renderMs, int bound) {}

    private VpFeed() {}

    /** The last closed 1 s window, or null before the first one (windowAtMs == 0). */
    public static Window window() {
        long at = FrameFeed.windowAtMs;
        if (at == 0) return null;
        return new Window(at, FrameFeed.budgetMs, FrameFeed.p50Ms, FrameFeed.p90Ms, FrameFeed.p99Ms, FrameFeed.maxMs,
            FrameFeed.mainMs, FrameFeed.gpuMs, FrameFeed.renderMs, FrameFeed.bound);
    }

    public static long lastHitchMs() { return FrameFeed.lastHitchMs; }

    /** Pure: the window says stutters the player sees — a 20 ms hitch in it, a recent 20 ms hitch, or p99 over 1.35 frames. */
    public static boolean stutter(Window w, long lastHitchMs, long nowMs) {
        if (w.maxMs() > 20) return true;
        if (lastHitchMs > 0 && nowMs - lastHitchMs <= 2500) return true;
        return w.budgetMs() > 0 && w.p99Ms() > 1.35 * w.budgetMs();
    }
}

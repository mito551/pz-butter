package vp.perf;

public class FeedTest {
    public static void main(String[] args) {
        // Window(atMs, budgetMs, p50, p90, p99, maxMs, mainMs, gpuMs, renderMs, bound)
        Feed.Window w = new Feed.Window(10_000, 16.7, 15, 16, 19, 19.5, 9, 8, 7, Feed.BALANCED);
        T.check(!Feed.stutter(w, 0, 10_500), "calm");
        T.check(Feed.stutter(w, 8_000, 10_000), "a hitch within 2.5 s");
        T.check(Feed.stutter(new Feed.Window(10_000, 1000 / 144.0, 6, 7, 9.5, 9.8, 5, 5, 5, Feed.BALANCED), 0, 10_000), "p99 above 1.35 frames, no 20 ms hitch");
        T.check(Feed.stutter(new Feed.Window(10_000, 16.7, 15, 16, 19, 25, 9, 8, 7, Feed.BALANCED), 0, 10_000), "a 20 ms hitch in the window");
        System.out.println("FeedTest ok");
    }
}

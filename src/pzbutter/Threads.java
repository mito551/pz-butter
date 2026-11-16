package pzbutter;

/** Which thread am I on. Each answer is one reference compare; the thread fields stay where they are written. */
public final class Threads {
    private Threads() {}

    public static boolean main() { return Thread.currentThread() == FrameClock.mainThread; }

    public static boolean render() { return Thread.currentThread() == PresentLog.renderThread; }

    public static void assertMain(String who) {
        assert FrameClock.mainThread == null || main() : who + " off the main thread";
    }

    public static void assertRender(String who) {
        assert PresentLog.renderThread == null || render() : who + " off the render thread";
    }
}

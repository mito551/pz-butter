package pzbutter;

/** Which thread am I on. Each answer is one reference compare; the thread fields stay where they are written. */
public final class Threads {
    private Threads() {}

    /** Which thread a holder's advice runs on: the game's main thread, the render thread, or any. */
    public enum Kind { MAIN, RENDER, ANY }

    /** The holder's @On, else its outer class's, else null. */
    static Kind of(Class<?> holder) {
        On o = holder.getAnnotation(On.class);
        if (o == null && holder.getDeclaringClass() != null) o = holder.getDeclaringClass().getAnnotation(On.class);
        return o == null ? null : o.value();
    }

    public static boolean main() { return Thread.currentThread() == FrameClock.mainThread; }

    public static boolean render() { return Thread.currentThread() == PresentLog.renderThread; }

    public static void assertMain(String who) {
        assert FrameClock.mainThread == null || main() : who + " off the main thread";
    }

    public static void assertRender(String who) {
        assert PresentLog.renderThread == null || render() : who + " off the render thread";
    }

    /** A fixed daemon pool whose threads carry the PZ Butter name and the given priority. */
    static java.util.concurrent.ExecutorService daemonPool(int n, String name, int priority) {
        return java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, n), r -> {
            Thread t = daemon(r, name);
            t.setPriority(priority);
            return t;
        });
    }

    /** A new, unstarted daemon thread (Plan 38 T10): the one way PZ Butter makes its background threads. Same argument order as Thread's. */
    static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** A JVM exit hook on its own thread, as Runtime.addShutdownHook does it. */
    static void onExit(Runnable r, String name) {
        Runtime.getRuntime().addShutdownHook(new Thread(r, name));
    }
}

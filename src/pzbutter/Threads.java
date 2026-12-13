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

    /** Shared bounded boot pool (audit N-08): caps concurrent boot I/O across ModReadAhead/ModInfoPrefetch so Wine wineserver and 6-core CPUs aren't oversubscribed. */
    private static volatile java.util.concurrent.ExecutorService bootPool;

    static java.util.concurrent.ExecutorService bootPool() {
        java.util.concurrent.ExecutorService p = bootPool;
        if (p == null || p.isShutdown()) {
            synchronized (Threads.class) {
                p = bootPool;
                if (p == null || p.isShutdown()) {
                    int cores = Runtime.getRuntime().availableProcessors();
                    int w = Math.max(2, Math.min(6, cores / 2));
                    bootPool = p = daemonPool(w, "PZButter-boot", Thread.NORM_PRIORITY - 1);
                }
            }
        }
        return p;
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

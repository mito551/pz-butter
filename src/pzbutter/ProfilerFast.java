package pzbutter;

/** profilerThreadMemo: GameProfiler.getInstance() on the game thread without the thread-local probe. */
public final class ProfilerFast {
    private ProfilerFast() {}

    private static volatile Object inst;
    private static volatile Thread thread;   // written after inst: a half-written pair is harmless

    public static Object get(ThreadLocal<?> tl) {
        Thread t = Thread.currentThread();
        if (t == thread) return inst;
        Object o = tl.get();
        if (thread == null && "MainThread".equals(t.getName())) { inst = o; thread = t; }
        return o;
    }

    static void resetForTest() { thread = null; inst = null; }
}

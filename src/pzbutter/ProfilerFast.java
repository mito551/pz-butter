package pzbutter;

/** profilerThreadMemo: GameProfiler.getInstance() on the game thread without the thread-local probe. */
public final class ProfilerFast {
    private ProfilerFast() {}

    private static volatile Object inst, renderInst;
    private static volatile Thread thread, renderThread;   // written after inst: a half-written pair is harmless
    private static volatile Thread validA, validB;

    public static Object get(ThreadLocal<?> tl) {
        Thread t = Thread.currentThread();
        if (t == thread) return inst;
        if (t == renderThread) return renderInst;
        Object o = tl.get();
        String name = t.getName();
        if (thread == null && "MainThread".equals(name)) { inst = o; thread = t; }
        else if (renderThread == null && "main".equals(name)) { renderInst = o; renderThread = t; }
        return o;
    }

    /** GameProfiler.isValidThread(): avoids ArrayList.contains(Thread.getName()) on every profiler probe (~1% MainThread). */
    public static boolean isValidThread(java.util.ArrayList<String> validNames) {
        Thread t = Thread.currentThread();
        if (t == validA || t == validB) return true;
        boolean ok = validNames.contains(t.getName());
        if (ok) {
            if (validA == null) validA = t;
            else if (validB == null) validB = t;
        }
        return ok;
    }

    static void resetForTest() { thread = null; inst = null; renderThread = null; renderInst = null; validA = null; validB = null; }
}

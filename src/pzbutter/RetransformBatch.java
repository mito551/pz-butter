package pzbutter;

import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * zbRetransformBatch (C-283): ZombieBuddy loads every Java mod inside one call, Loader.loadMods, and asks the JVM to
 * retransform the already loaded classes each mod patches, one call per mod or class (2197 class retransforms, 1639 JVM
 * calls and 70 s of stop-the-world time in one session on the full list). The cost is per JVM call, not per class
 * (ZbAccess.retransform). While loadMods runs, ZombieBuddy's Instrumentation is swapped for one that holds those calls
 * from that thread; at the end ONE call retransforms them all. A retransform starts from the original bytes and runs every
 * registered transformer, so the final classes are the same.
 */
final class RetransformBatch {
    private RetransformBatch() {}

    static final Guard guard = new Guard("zbRetransformBatch");
    private static final ThreadLocal<Boolean> inner = ThreadLocal.withInitial(() -> false);

    interface Body { void run() throws Throwable; }

    /** True while this thread runs a window's body. */
    static boolean inner() { return inner.get(); }

    private static final String LOADER = "me.zed_0xff.zombie_buddy.Loader";

    /** ZbHooks.loadModsEnter: true when we ran ZombieBuddy's loadMods ourselves (skip its body); false: its own body runs. */
    static boolean aroundLoadMods(java.util.List<String> ids) { return aroundLoadMods(LOADER, ids); }

    static boolean aroundLoadMods(String loaderClassName, java.util.List<String> ids) {
        if (!guard.on || inner()) return false;   // inner: the prefix again, from our own call below
        Instrumentation real;
        java.lang.reflect.Method m;
        try {
            real = ZbAccess.instrumentation(loaderClassName);
            if (real == null) return false;
            m = Class.forName(loaderClassName, false, ClassLoader.getSystemClassLoader()).getDeclaredMethod("loadMods", java.util.List.class);
            m.setAccessible(true);
        } catch (Throwable t) { guard.fail(t); return false; }
        boolean[] ran = {false};
        try {
            window(real, i -> ZbAccess.setInstrumentation(loaderClassName, i), () -> {
                try { m.invoke(null, ids); ran[0] = true; }
                catch (java.lang.reflect.InvocationTargetException e) { ran[0] = true; throw e.getCause(); }
            });
        } catch (Throwable t) {
            if (ran[0]) throw RetransformBatch.<RuntimeException>sneaky(t);   // ZombieBuddy's own failure, as loadMods would have thrown it
            guard.fail(t);
            return false;   // our call never reached ZombieBuddy's body: the stock body runs
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T { throw (T) t; }

    /**
     * Runs {@code body} with {@code set} given a holding Instrumentation, then gives {@code set} the real one back and
     * retransforms what was held in one call. The body's exception reaches the caller after that.
     */
    static void window(Instrumentation real, Consumer<Instrumentation> set, Body body) throws Throwable {
        Deferring hold = new Deferring(real, Thread.currentThread());
        set.accept(hold);
        inner.set(true);
        try {
            body.run();
        } finally {
            set.accept(real);
            inner.set(false);
            hold.closed = true;
            flush(real, hold.held(), hold.calls());
        }
    }

    static int flush(Instrumentation real, List<Class<?>> held) { return flush(real, held, held.size()); }

    /** One retransform for every held class the JVM can still modify; one per class if that call fails. Returns how many were retransformed. */
    private static int flush(Instrumentation real, List<Class<?>> held, int calls) {
        List<Class<?>> todo = new ArrayList<>(held.size());
        for (Class<?> c : held) if (real.isModifiableClass(c)) todo.add(c);
        if (todo.isEmpty()) return 0;
        long t0 = System.nanoTime();
        try {
            real.retransformClasses(todo.toArray(new Class<?>[0]));
            Log.say("zbRetransformBatch: " + calls + " calls held, " + todo.size() + " classes, one retransform in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
            return todo.size();
        } catch (Throwable batch) {
            int ok = 0;
            for (Class<?> c : todo) {
                try { real.retransformClasses(c); ok++; }
                catch (Throwable t) { Log.say("zbRetransformBatch: retransform " + c.getName() + " failed: " + t); }
            }
            Log.say("zbRetransformBatch: " + calls + " calls held, " + todo.size() + " classes, one retransform in " + (System.nanoTime() - t0) / 1_000_000
                + " ms, fallback one by one: " + ok + " of " + todo.size() + " (" + batch + ")");
            return ok;
        }
    }

    /** ZombieBuddy's Instrumentation, except that the owner thread's retransforms are held until the window closes. */
    static final class Deferring extends InstrumentationProxy {
        private final Thread owner;
        private final LinkedHashSet<Class<?>> held = new LinkedHashSet<>();
        private int calls;
        private volatile boolean closed;

        Deferring(Instrumentation d, Thread owner) { super(d); this.owner = owner; }

        @Override public void retransformClasses(Class<?>... cs) throws java.lang.instrument.UnmodifiableClassException {
            if (closed || Thread.currentThread() != owner) { d.retransformClasses(cs); return; }
            calls++;
            for (Class<?> c : cs) held.add(c);
        }

        List<Class<?>> held() { return new ArrayList<>(held); }
        int calls() { return calls; }
    }
}

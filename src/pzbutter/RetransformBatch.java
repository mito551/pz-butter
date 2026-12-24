package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * zbRetransformBatch (C-283): ZombieBuddy loads every Java mod inside one call, Loader.loadMods, and asks the JVM to
 * retransform the already loaded classes each mod patches, one call per mod or class (2197 class retransforms, 1639 JVM
 * calls and 70 s of stop-the-world time in one session on the full list). The cost is per JVM call, not per class
 * (ZbAccess.retransform). While loadMods runs, ZombieBuddy's Instrumentation is swapped for one that holds those calls
 * from that thread; at the end ONE call retransforms them all. A retransform starts from the original bytes and runs every
 * registered transformer, so the final classes are the same.
 *
 * <p>A mod may also read a live class back while it loads (ByteBuddy's {@code ClassFileLocator.ForInstrumentation}: a transformer comes
 * in, one retransform hands it the bytes, it goes out again; Physical Bullets checks its hooks that way). It needs the answer at once:
 * the first such question refreshes the classes its mod has just patched, in one call, and the next ones read those bytes.
 *
 * <p>A class that loads inside a transformer's call reaches no transformer, and ZombieBuddy's weaving loads the classes a hooked method
 * names. Without the batch the next mod's own retransform gives such a class its hooks (Atmospheric Light on Viewpoint's ShaderPacks);
 * with it nothing comes after, so {@link #missed} looks for them.
 */
final class RetransformBatch {
    private RetransformBatch() {}

    static final Guard guard = new Guard("zbRetransformBatch");
    private static final ThreadLocal<Boolean> inner = ThreadLocal.withInitial(() -> false);

    interface Body { void run() throws Throwable; }

    /** True while this thread runs a window's body. */
    static boolean inner() { return inner.get(); }

    /** ZbHooks.loadModsEnter: true when we ran ZombieBuddy's loadMods ourselves (skip its body); false: its own body runs. */
    static boolean aroundLoadMods(java.util.List<String> ids) { return aroundLoadMods(ZbAccess.LOADER, ids); }

    static boolean aroundLoadMods(String loaderClassName, java.util.List<String> ids) {
        if (!guard.on || inner()) return false;   // inner: the prefix again, from our own call below
        Instrumentation real;
        java.lang.reflect.Method m;
        try {
            real = ZbAccess.instrumentation(loaderClassName);
            if (real == null) return false;
            m = ZbAccess.loadModsMethod(loaderClassName);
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
        Seen seen = new Seen(real);
        set.accept(hold);
        inner.set(true);
        try {
            body.run();
        } finally {
            set.accept(real);
            inner.set(false);
            hold.closed = true;
            flush(real, hold.held(), hold.calls());
            missed(real, seen);
        }
    }

    /** Which classes went through the transformers when they loaded, until it is removed. */
    static final class Seen implements ClassFileTransformer {
        private final java.util.Set<String> names = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final java.util.Set<Class<?>> before = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        Seen(Instrumentation real) {
            real.addTransformer(this, false);
            for (Class<?> c : real.getAllLoadedClasses()) before.add(c);
        }

        @Override public byte[] transform(ClassLoader l, String name, Class<?> type, java.security.ProtectionDomain pd, byte[] bytes) {
            if (type == null && name != null) names.add(name);
            return null;
        }

        /** Loaded since then without passing a transformer; a class is named once. ZombieBuddy, ByteBuddy and PZ Butter have no hooks on them. */
        List<Class<?>> unseen(Instrumentation real) {
            List<Class<?>> out = new ArrayList<>();
            for (Class<?> c : real.getAllLoadedClasses()) {
                if (!before.add(c) || c.getClassLoader() != ClassLoader.getSystemClassLoader() || !real.isModifiableClass(c)) continue;
                String n = c.getName();
                if (names.contains(n.replace('.', '/')) || n.startsWith("pzbutter.") || n.startsWith("net.bytebuddy.") || n.startsWith("me.zed_0xff.")) continue;
                out.add(c);
            }
            return out;
        }
    }

    /** Gives the classes no transformer has seen their turn. That can load more of them, so it asks again. */
    private static void missed(Instrumentation real, Seen seen) {
        try {
            for (int round = 0; round < 4; round++) {
                List<Class<?>> todo = seen.unseen(real);
                if (todo.isEmpty()) return;
                flush(real, todo);
                Log.say("zbRetransformBatch: those " + todo.size() + " classes had loaded while others were woven: "
                    + todo.stream().limit(12).map(Class::getName).collect(java.util.stream.Collectors.joining(", ")) + (todo.size() > 12 ? ", ..." : ""));
            }
        } catch (Throwable t) { Log.say("zbRetransformBatch: classes loaded while others were woven may lack their hooks: " + t); }
        finally { real.removeTransformer(seen); }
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
        /** Held since the newest transformer came in: what the mod that loads now has patched. */
        private final LinkedHashSet<Class<?>> fresh = new LinkedHashSet<>();
        private final Map<Class<?>, byte[]> read = new HashMap<>();
        private ClassFileTransformer reader;

        Deferring(Instrumentation d, Thread owner) { super(d); this.owner = owner; }

        @Override public void retransformClasses(Class<?>... cs) throws UnmodifiableClassException {
            if (closed || Thread.currentThread() != owner) { d.retransformClasses(cs); return; }
            if (reader != null) { for (Class<?> c : cs) answer(c); return; }
            calls++;
            for (Class<?> c : cs) { held.add(c); fresh.add(c); read.remove(c); }
        }

        @Override public void addTransformer(ClassFileTransformer t, boolean canRetransform) {
            d.addTransformer(t, canRetransform);
            if (closed || Thread.currentThread() != owner) return;
            if (t.getClass().getName().contains("ClassFileLocator$ForInstrumentation")) reader = t;
            else { fresh.clear(); read.clear(); }
        }

        @Override public boolean removeTransformer(ClassFileTransformer t) {
            if (t == reader) reader = null;
            return d.removeTransformer(t);
        }

        /** Hands {@link #reader} the live bytes of c. */
        private void answer(Class<?> c) throws UnmodifiableClassException {
            byte[] known = read.get(c);
            if (known != null) {
                try { reader.transform(c.getClassLoader(), c.getName().replace('.', '/'), c, c.getProtectionDomain(), known); return; }
                catch (Exception e) { read.remove(c); }   // ask the JVM instead
            }
            LinkedHashSet<Class<?>> now = new LinkedHashSet<>();
            now.add(c);
            for (Class<?> f : fresh) if (d.isModifiableClass(f)) now.add(f);
            // comes in last, so it sees what every other transformer made of the class
            ClassFileTransformer keep = new ClassFileTransformer() {
                @Override public byte[] transform(ClassLoader l, String name, Class<?> type, java.security.ProtectionDomain pd, byte[] bytes) {
                    if (type != null && now.contains(type) && Thread.currentThread() == owner) read.put(type, bytes);
                    return null;
                }
            };
            d.addTransformer(keep, true);
            try {
                d.retransformClasses(now.toArray(new Class<?>[0]));
                held.removeAll(now);
                fresh.clear();
            } catch (Throwable batch) {
                read.clear();
                d.retransformClasses(c);   // the mod's own question, with its own failure
            } finally { d.removeTransformer(keep); }
        }

        List<Class<?>> held() { return new ArrayList<>(held); }
        int calls() { return calls; }
    }
}

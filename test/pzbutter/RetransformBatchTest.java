package pzbutter;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** C-283: ZombieBuddy's retransforms during loadMods are held and done in one JVM call. */
final class RetransformBatchTest {
    private RetransformBatchTest() {}

    static final Class<?> A = String.class, B = Integer.class, C = Long.class;

    /** Records every call that reaches the real Instrumentation. */
    static final class Fake extends InstrumentationProxy {
        final List<List<Class<?>>> calls = new ArrayList<>();
        final List<ClassDefinition> redefined = new ArrayList<>();
        boolean failBatch;
        Set<Class<?>> bad = Set.of(), frozen = Set.of();

        Fake() { super(null); }

        @Override public synchronized void retransformClasses(Class<?>... cs) throws UnmodifiableClassException {
            calls.add(List.of(cs));
            if (failBatch && cs.length > 1) throw new UnmodifiableClassException("batch");
            for (Class<?> c : cs) if (bad.contains(c)) throw new UnmodifiableClassException(c.getName());
        }
        @Override public boolean isModifiableClass(Class<?> c) { return !frozen.contains(c); }
        @Override public void redefineClasses(ClassDefinition... defs) { redefined.addAll(List.of(defs)); }
    }

    static Instrumentation cur;

    static void run() throws Exception {
        try { all(); } catch (Exception | Error e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void all() throws Throwable {
        heldCallsBecomeOneRetransform();
        otherThreadPassesThrough();
        redefinePassesThrough();
        batchFailureFallsBackPerClass();
        unmodifiableDropped();
        emptyWindowNoCall();
        windowRestoresAndFlushesOnThrow();
        secondWindowStartsEmpty();
        innerOnlyInside();
        staleHolderPassesThrough();
        zbAccessUnwraps();
        hookOffIsStock();
        aroundRunsLoaderOnceAndBatches();
        aroundRethrowsLoaderFailure();
        aroundInsideWindowIsStock();
    }

    /** Stands in for ZombieBuddy's Loader: the same static field and method names. */
    static final class FakeLoader {
        static Instrumentation g_instrumentation;
        static int runs;
        static RuntimeException fail;
        static void loadMods(List<String> mods) throws Exception {
            runs++;
            g_instrumentation.retransformClasses(A);
            g_instrumentation.retransformClasses(B);
            if (fail != null) throw fail;
        }
    }

    /** Key on: ZombieBuddy's loadMods runs once, through our call, and its two retransforms become one. */
    static void aroundRunsLoaderOnceAndBatches() {
        Fake f = new Fake();
        FakeLoader.g_instrumentation = f; FakeLoader.runs = 0; FakeLoader.fail = null;
        RetransformBatch.guard.on = true;
        try {
            assert RetransformBatch.aroundLoadMods(FakeLoader.class.getName(), List.of("x")) : "we ran the body";
        } finally { RetransformBatch.guard.on = false; }
        assert FakeLoader.runs == 1 : FakeLoader.runs;
        assert f.calls.equals(List.of(List.of(A, B))) : f.calls;
        assert FakeLoader.g_instrumentation == f : "field restored";
        FakeLoader.g_instrumentation = null;
    }

    /** ZombieBuddy's own exception leaves the hook unchanged (not wrapped), after the held classes are retransformed. */
    static void aroundRethrowsLoaderFailure() {
        Fake f = new Fake();
        FakeLoader.g_instrumentation = f; FakeLoader.runs = 0; FakeLoader.fail = new IllegalStateException("mod jar");
        RetransformBatch.guard.on = true;
        RuntimeException got = null;
        try { RetransformBatch.aroundLoadMods(FakeLoader.class.getName(), List.of()); }
        catch (RuntimeException e) { got = e; }
        finally { RetransformBatch.guard.on = false; }
        assert got == FakeLoader.fail : "same exception object: " + got;
        assert f.calls.equals(List.of(List.of(A, B))) : f.calls;
        assert RetransformBatch.guard.on == false && FakeLoader.g_instrumentation == f;
        FakeLoader.g_instrumentation = null; FakeLoader.fail = null;
    }

    /** Re-entered from our own reflective call (the ZbTransform prefix runs again): answer "run the body", never a second window. */
    static void aroundInsideWindowIsStock() throws Throwable {
        Fake f = new Fake();
        FakeLoader.g_instrumentation = f; FakeLoader.runs = 0; FakeLoader.fail = null;
        boolean[] r = {true};
        RetransformBatch.guard.on = true;
        try {
            RetransformBatch.window(new Fake(), x -> cur = x, () -> r[0] = RetransformBatch.aroundLoadMods(FakeLoader.class.getName(), List.of()));
        } finally { RetransformBatch.guard.on = false; }
        assert !r[0] : "inside a window the hook answers 'run the body'";
        assert FakeLoader.runs == 0 : "the loader is not run a second time: " + FakeLoader.runs;
        FakeLoader.g_instrumentation = null;
    }

    /** PZ Butter's own code asks ZbAccess during a window and must get the real Instrumentation (its own batch runs at once, as today). */
    static void zbAccessUnwraps() throws Throwable {
        Fake f = new Fake();
        String name = FakeLoader.class.getName();
        FakeLoader.g_instrumentation = new RetransformBatch.Deferring(f, Thread.currentThread());
        assert ZbAccess.instrumentation(name) == f : "unwrapped";
        assert ZbAccess.setInstrumentation(name, f) && FakeLoader.g_instrumentation == f : "setter writes the field";
        FakeLoader.g_instrumentation = null;
    }

    /** Key off: the hook does nothing and ZombieBuddy's own loadMods body runs (default is now on). */
    static void hookOffIsStock() {
        Settings.load(SelfTest.write("enabled=true\n"));
        RetransformBatch.guard.arm();
        assert RetransformBatch.guard.on : "on by default";
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=6\nzbRetransformBatch=false\n"));
        RetransformBatch.guard.arm();
        assert !RetransformBatch.guard.on : "off when disabled";
        assert !RetransformBatch.aroundLoadMods(List.of()) : "stock body runs";
    }

    /** ByteBuddy keeps the Instrumentation it was given (reset, later installs): after the window that copy must act at once. */
    static void staleHolderPassesThrough() throws Throwable {
        Fake f = new Fake();
        Instrumentation[] kept = new Instrumentation[1];
        RetransformBatch.window(f, x -> cur = x, () -> kept[0] = cur);
        kept[0].retransformClasses(C);
        assert f.calls.equals(List.of(List.of(C))) : f.calls;
    }

    static void heldCallsBecomeOneRetransform() throws Throwable {
        Fake f = new Fake();
        RetransformBatch.window(f, x -> cur = x, () -> {
            cur.retransformClasses(A);
            cur.retransformClasses(B, A);
            cur.retransformClasses(C);
            assert f.calls.isEmpty() : "held until the window closes: " + f.calls;
        });
        assert f.calls.equals(List.of(List.of(A, B, C))) : f.calls;
        assert cur == f : "the real Instrumentation is back";
    }

    static void otherThreadPassesThrough() throws Throwable {
        Fake f = new Fake();
        RetransformBatch.window(f, x -> cur = x, () -> {
            Instrumentation w = cur;
            Thread t = new Thread(() -> { try { w.retransformClasses(B); } catch (Exception e) { throw new RuntimeException(e); } });
            t.start(); t.join();
            assert f.calls.equals(List.of(List.of(B))) : "another thread's call runs at once: " + f.calls;
            cur.retransformClasses(A);
        });
        assert f.calls.equals(List.of(List.of(B), List.of(A))) : f.calls;
    }

    static void redefinePassesThrough() throws Throwable {
        Fake f = new Fake();
        ClassDefinition def = new ClassDefinition(A, new byte[0]);
        RetransformBatch.window(f, x -> cur = x, () -> {
            cur.redefineClasses(def);
            assert f.redefined.equals(List.of(def)) : "a redefinition is not held";
        });
    }

    static void batchFailureFallsBackPerClass() throws Throwable {
        Fake f = new Fake();
        f.failBatch = true;
        f.bad = Set.of(B);
        String out = captured(() -> {
            int n = RetransformBatch.flush(f, List.of(A, B, C));
            assert n == 2 : n;
        });
        assert f.calls.equals(List.of(List.of(A, B, C), List.of(A), List.of(B), List.of(C))) : f.calls;
        assert out.contains("zbRetransformBatch: retransform java.lang.Integer failed") : out;
    }

    static void unmodifiableDropped() throws Throwable {
        Fake f = new Fake();
        f.frozen = Set.of(B);
        RetransformBatch.window(f, x -> cur = x, () -> cur.retransformClasses(A, B));
        assert f.calls.equals(List.of(List.of(A))) : f.calls;
    }

    static void emptyWindowNoCall() throws Throwable {
        Fake f = new Fake();
        String out = captured(() -> RetransformBatch.window(f, x -> cur = x, () -> {}));
        assert f.calls.isEmpty() : f.calls;
        assert !out.contains("zbRetransformBatch") : out;
    }

    static void windowRestoresAndFlushesOnThrow() throws Throwable {
        Fake f = new Fake();
        IllegalStateException boom = new IllegalStateException("zb");
        Throwable got = null;
        try {
            RetransformBatch.window(f, x -> cur = x, () -> { cur.retransformClasses(A); throw boom; });
        } catch (Throwable t) { got = t; }
        assert got == boom : "ZombieBuddy's own exception reaches the caller: " + got;
        assert cur == f : "field restored";
        assert f.calls.equals(List.of(List.of(A))) : "held classes still retransformed: " + f.calls;
        assert !RetransformBatch.inner();
    }

    static void secondWindowStartsEmpty() throws Throwable {
        Fake f = new Fake();
        RetransformBatch.window(f, x -> cur = x, () -> cur.retransformClasses(A));
        RetransformBatch.window(f, x -> cur = x, () -> cur.retransformClasses(B));
        assert f.calls.equals(List.of(List.of(A), List.of(B))) : f.calls;
    }

    static void innerOnlyInside() throws Throwable {
        assert !RetransformBatch.inner();
        boolean[] in = new boolean[1];
        RetransformBatch.window(new Fake(), x -> cur = x, () -> in[0] = RetransformBatch.inner());
        assert in[0] : "inner() is true inside the window";
        assert !RetransformBatch.inner();
    }

    interface Run { void run() throws Throwable; }

    /** What the code under test printed (Log.say goes to System.out). */
    static String captured(Run r) throws Throwable {
        var old = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buf, true));
        try { r.run(); } finally { System.setOut(old); }
        return buf.toString();
    }
}

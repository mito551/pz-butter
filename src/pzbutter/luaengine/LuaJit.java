package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.Prototype;

/**
 * luaJit (C-172): hot Kahlua functions compiled to JVM bytecode. Task 2: compile on demand (tests), run the compiled class
 * from the luaMainloop hook. The background queue, the threshold and the cache come in later tasks.
 */
public final class LuaJit {
    private LuaJit() {}

    static final Guard guard = new Guard("luaJit", () -> {});
    static final Object NEVER = new Object();    // pzb$jit value: never compile this prototype
    static final Object QUEUED = new Object();   // pzb$jit value: compile requested
    static final int THRESHOLD = 1000;
    static volatile int threshold = THRESHOLD;   // tests set 1
    private static final java.util.concurrent.ConcurrentHashMap<String, LuaJitCompiled> BY_KEY = new java.util.concurrent.ConcurrentHashMap<>();
    static volatile boolean testSync;            // tests: compile on the calling thread at the threshold

    /** The fields LuaJitRewrite.prototype added; static final so C2 folds the handles. */
    static final class F {
        static final VarHandle JIT, CALLS, RESTORE_TOP;
        static {
            try {
                MethodHandles.Lookup pub = MethodHandles.publicLookup();
                JIT = pub.unreflectVarHandle(Prototype.class.getField("pzb$jit"));
                CALLS = pub.unreflectVarHandle(Prototype.class.getField("pzb$calls"));
                RESTORE_TOP = MethodHandles.privateLookupIn(LuaCallFrame.class, MethodHandles.lookup()).findVarHandle(LuaCallFrame.class, "restoreTop", boolean.class);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger QUEUED_N = new java.util.concurrent.atomic.AtomicInteger(), COMPILED_N = new java.util.concurrent.atomic.AtomicInteger(),
        DECLINED_N = new java.util.concurrent.atomic.AtomicInteger(), CACHED_N = new java.util.concurrent.atomic.AtomicInteger(), FAILED_N = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile java.util.concurrent.ExecutorService pool;
    private static volatile boolean summarised;

    /** The interpreter rewrite ran: read the key; the instruction census counts raw opcodes, so it keeps the JIT off. */
    static void arm() {
        guard.arm();
        if (guard.on && Settings.flag("devLuaOpCensus")) guard.on = false;
    }

    /** The luaMainloop hook, after a frame switch reloaded the code array. Only a Lua error from compiled code leaves it. */
    public static void at(KahluaThread t, LuaCallFrame f) {
        LuaJitCompiled c = null;
        try {
            if (!guard.on || zombie.core.Core.debug || LuaLoadGate.tracing) return;   // the stepper and the tracer see every instruction
            Prototype p = f.closure.prototype;
            Object j = F.JIT.getAcquire(p);
            if (j instanceof LuaJitCompiled k) c = k;
            else if (j == null && f.pc == 0) {
                int n = (int) F.CALLS.get(p) + 1;
                F.CALLS.set(p, n);
                if (n == threshold) {
                    if (testSync) c = compileNow(p);
                    else if (F.JIT.compareAndSet(p, null, QUEUED)) queue(p);
                }
            }
        } catch (Throwable x) {
            try { guard.fail(x); } catch (Throwable ignored) { /* never throws */ }
            return;
        }
        if (c == null) return;
        try {
            // the stock code right after the hook restores the top after a call that wanted its results counted; compiled code must see it first
            if (f.pc != 0 && (boolean) F.RESTORE_TOP.get(f)) f.setTop(f.closure.prototype.maxStacksize);
            c.run(t, f);   // an error of the Lua program propagates as the stock case body's would
        } catch (LinkageError e) {   // the class itself is broken: never use it again, count a failure
            try { F.JIT.setRelease(f.closure.prototype, NEVER); guard.fail(e); } catch (Throwable ignored) { /* never throws */ }
            throw new RuntimeException("luaJit internal error", e);
        }
    }

    private static void queue(Prototype p) {
        QUEUED_N.incrementAndGet();
        java.util.concurrent.ExecutorService x = pool;
        if (x == null) synchronized (LuaJit.class) { x = pool == null ? (pool = Threads.daemonPool(1, "pzb-luajit", Thread.MIN_PRIORITY)) : pool; }
        x.execute(() -> compileNow(p));
    }

    /** One line, once, at world start. */
    public static void printSummaryOnce() {
        if (summarised || !guard.on) return;
        summarised = true;
        Log.say("luaJit: " + COMPILED_N + " compiled, " + CACHED_N + " from cache, " + DECLINED_N + " too big, " + QUEUED_N + " queued, " + FAILED_N + " failed");
    }

    /** Compile and define now; null (and the prototype marked NEVER) when the compiler declines. */
    static LuaJitCompiled compileNow(Prototype p) {
        try {
            String key = LuaJitCompiler.key(p);
            LuaJitCompiled c = BY_KEY.get(key);   // two prototypes with the same key share one class
            if (c == null) {
                LuaJitCache.ensure();
                c = LuaJitCache.lookup(key);
                if (c != null) CACHED_N.incrementAndGet();
                else {
                    String name = LuaJitCompiler.className(key);
                    byte[] bytes = LuaJitCompiler.compile(p, name);
                    if (bytes == null) { F.JIT.setRelease(p, NEVER); DECLINED_N.incrementAndGet(); return null; }
                    c = (LuaJitCompiled) MethodHandles.lookup().defineClass(bytes).getDeclaredConstructor().newInstance();
                    LuaJitCache.compiled(name, bytes);
                    COMPILED_N.incrementAndGet();
                }
                BY_KEY.put(key, c);
            }
            F.JIT.setRelease(p, c);
            return c;
        } catch (Throwable t) {
            FAILED_N.incrementAndGet();
            try { F.JIT.setRelease(p, NEVER); guard.fail(t); } catch (Throwable ignored) { /* never throws */ }
            return null;
        }
    }

    static int compiled() { return BY_KEY.size(); }

}

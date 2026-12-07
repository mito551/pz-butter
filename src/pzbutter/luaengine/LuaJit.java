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
        static final VarHandle JIT, CALLS;
        static {
            try {
                MethodHandles.Lookup pub = MethodHandles.publicLookup();
                JIT = pub.unreflectVarHandle(Prototype.class.getField("pzb$jit"));
                CALLS = pub.unreflectVarHandle(Prototype.class.getField("pzb$calls"));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** The luaMainloop hook, after a frame switch reloaded the code array. Only a Lua error from compiled code leaves it. */
    public static void at(KahluaThread t, LuaCallFrame f) {
        LuaJitCompiled c = null;
        try {
            Prototype p = f.closure.prototype;
            Object j = F.JIT.getAcquire(p);
            if (j instanceof LuaJitCompiled k) c = k;
            else if (j == NEVER) return;
            else if (f.pc == 0 && testSync) {
                int n = (int) F.CALLS.get(p) + 1;
                F.CALLS.set(p, n);
                if (n >= threshold) c = compileNow(p);
            }
        } catch (Throwable x) {
            try { guard.fail(x); } catch (Throwable ignored) { /* never throws */ }
            return;
        }
        if (c != null) c.run(t, f);   // an error of the Lua program propagates as the stock case body's would
    }

    static int compiled() { return BY_KEY.size(); }

    /** Compile and define now; null (and the prototype marked NEVER) when the compiler declines. */
    static LuaJitCompiled compileNow(Prototype p) {
        try {
            String key = LuaJitCompiler.key(p);
            LuaJitCompiled c = BY_KEY.get(key);   // two prototypes with the same key share one class
            if (c == null) {
                byte[] bytes = LuaJitCompiler.compile(p, LuaJitCompiler.className(key));
                if (bytes == null) { F.JIT.setRelease(p, NEVER); return null; }
                c = (LuaJitCompiled) MethodHandles.lookup().defineClass(bytes).getDeclaredConstructor().newInstance();
                BY_KEY.put(key, c);
            }
            F.JIT.setRelease(p, c);
            return c;
        } catch (Throwable t) {
            try { F.JIT.setRelease(p, NEVER); guard.fail(t); } catch (Throwable ignored) { /* never throws */ }
            return null;
        }
    }
}

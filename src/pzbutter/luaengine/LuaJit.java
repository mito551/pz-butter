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
    static volatile int cachedThreshold = THRESHOLD;   // entries after which a class that is already cached installs; luaJitCachedThreshold
    static volatile int threshold = THRESHOLD;   // tests set 1
    private static final java.util.concurrent.ConcurrentHashMap<String, LuaJitCompiled> BY_KEY = new java.util.concurrent.ConcurrentHashMap<>();
    static volatile boolean testSync;            // tests: compile on the calling thread at the threshold

    /** The private handle to LuaCallFrame.restoreTop; static final so C2 folds it. */
    static final class F {
        static final VarHandle RESTORE_TOP;
        static {
            try { RESTORE_TOP = MethodHandles.privateLookupIn(LuaCallFrame.class, MethodHandles.lookup()).findVarHandle(LuaCallFrame.class, "restoreTop", boolean.class); }
            catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /**
     * Per-prototype state (entry count, the compiled class, NEVER or QUEUED) in an open-addressed table keyed by identity: Prototype is
     * defined before our transformer runs, so no field can be added to it. Slots are claimed with a compare-and-set and never freed (the table
     * holds its prototypes for the session; when it is full a prototype is simply never compiled).
     * ponytail: 262,144 slots, probe 24; grow or evict if a mod list calls more Lua functions than that.
     */
    static final class T {
        static final int SIZE = 1 << 18, MASK = SIZE - 1, PROBE = 24;
        static final java.util.concurrent.atomic.AtomicReferenceArray<Prototype> KEYS = new java.util.concurrent.atomic.AtomicReferenceArray<>(SIZE);
        static final java.util.concurrent.atomic.AtomicReferenceArray<Object> JIT = new java.util.concurrent.atomic.AtomicReferenceArray<>(SIZE);
        static final int[] CALLS = new int[SIZE];   // racy increments: the threshold is approximate

        private static int start(Prototype p) { return (System.identityHashCode(p) * 0x9E3779B1) >>> 14 & MASK; }

        /** The slot of p, or -1 when it has none (claim: take a free one). */
        static int slot(Prototype p, boolean claim) {
            int i = start(p);
            for (int n = 0; n < PROBE; n++, i = (i + 1) & MASK) {
                Prototype k = KEYS.getAcquire(i);
                if (k == p) return i;
                if (k == null) {
                    if (!claim) return -1;
                    if (KEYS.compareAndSet(i, null, p) || KEYS.getAcquire(i) == p) return i;
                }
            }
            return -1;
        }

        static void reset() {
            for (int i = 0; i < SIZE; i++) { KEYS.setRelease(i, null); JIT.setRelease(i, null); CALLS[i] = 0; }
        }
    }

    /** The state of p: a LuaJitCompiled, NEVER, QUEUED or null. */
    /** How many times the interpreter entered p this session (approximate, 0 = never or no slot). */
    static int entries(Prototype p) { int s = T.slot(p, false); return s < 0 ? 0 : T.CALLS[s]; }

    static Object jit(Prototype p) { int s = T.slot(p, false); return s < 0 ? null : T.JIT.getAcquire(s); }

    /** Ultra-fast compiled-only lookup for inline CALL fast path (returns null if not yet compiled). */
    static LuaJitCompiled compiledFast(Prototype p) {
        int s = T.slot(p, false);
        return s >= 0 && T.JIT.getAcquire(s) instanceof LuaJitCompiled k ? k : null;
    }

    static void setJit(Prototype p, Object v) { int s = T.slot(p, true); if (s >= 0) T.JIT.setRelease(s, v); }

    private static final java.util.concurrent.atomic.AtomicInteger QUEUED_N = new java.util.concurrent.atomic.AtomicInteger(), COMPILED_N = new java.util.concurrent.atomic.AtomicInteger(),
        DECLINED_N = new java.util.concurrent.atomic.AtomicInteger(), CACHED_N = new java.util.concurrent.atomic.AtomicInteger(), FAILED_N = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile java.util.concurrent.ExecutorService pool;
    private static volatile boolean summarised;

    /** The interpreter rewrite ran: read the key; the instruction census counts raw opcodes, so it keeps the JIT off. */
    static void arm() {
        guard.arm();
        if (guard.on && Settings.flag("devLuaOpCensus")) guard.on = false;
        int ct = Settings.num("luaJitCachedThreshold");
        cachedThreshold = ct <= 0 ? THRESHOLD : Math.min(THRESHOLD, ct);
        if (guard.on && cachedThreshold < threshold) LuaJitCache.ensure();   // reads the cache list here, not on the first Lua call
    }

    /** The luaMainloop hook, after a frame switch reloaded the code array. Only a Lua error from compiled code leaves it. */
    public static void at(KahluaThread t, LuaCallFrame f) {
        LuaJitCompiled c = null;
        try {
            if (!guard.on || zombie.core.Core.debug || LuaLoadGate.tracing) return;   // the stepper and the tracer see every instruction
            Prototype p = f.closure.prototype;
            int s = T.slot(p, f.pc == 0);
            if (s < 0) return;
            Object j = T.JIT.getAcquire(s);
            if (j instanceof LuaJitCompiled k) c = k;
            else if (j == null && f.pc == 0) {
                int n = ++T.CALLS[s];
                if (n == cachedThreshold && n < threshold && LuaJitCache.has(LuaJitCompiler.key(p))) c = compileNow(p);   // a class that is already in the cache installs early
                else if (n == threshold) {
                    if (testSync) c = compileNow(p);
                    else if (T.JIT.compareAndSet(s, null, QUEUED)) queue(p);
                }
            }
        } catch (Throwable x) {
            try { guard.fail(x); } catch (Throwable ignored) { /* never throws */ }
            return;
        }
        if (c == null) return;
        try {
            // the stock code right after the hook restores the top after a call that wanted its results counted; compiled code must see it first,
            // and it consumes the flag: left set, the stock restore after the hook would run again after compiled code that ends on a call
            // whose arguments are counted (VARARG, then CALL with B = 0) and cut them off at maxStacksize
            if (f.pc != 0 && (boolean) F.RESTORE_TOP.get(f)) { f.setTop(f.closure.prototype.maxStacksize); F.RESTORE_TOP.set(f, false); }
            c.run(t, f);   // an error of the Lua program propagates as the stock case body's would
        } catch (LinkageError e) {   // the class itself is broken: never use it again, count a failure
            try { setJit(f.closure.prototype, NEVER); guard.fail(e); } catch (Throwable ignored) { /* never throws */ }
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
        selfCheckOnce();   // here, on the game thread with the loading done: the check must not run beside the game's own Lua load (C-172, 2026-12-08)
        LuaBake.start();
        Log.say("luaJit: self-check " + selfCheckResult + "; " + COMPILED_N + " compiled, " + CACHED_N + " from cache, " + DECLINED_N + " too big, " + QUEUED_N + " queued, " + FAILED_N + " failed");
    }

    /** Compile and define now; null (and the prototype marked NEVER) when the compiler declines. */
    static LuaJitCompiled compileNow(Prototype p) {
        try {
            String key = LuaJitCompiler.key(p);
            LuaJitCompiled c = BY_KEY.get(key);   // two prototypes with the same key share one class
            if (c == null) {
                LuaJitCache.ensure();
                if (LuaJitCache.wasDeclined(key)) { setJit(p, NEVER); return null; }
                c = LuaJitCache.lookup(key);
                if (c != null) CACHED_N.incrementAndGet();
                else {
                    String name = LuaJitCompiler.className(key);
                    byte[] bytes = LuaJitCompiler.compile(p, name);
                    if (bytes == null) { setJit(p, NEVER); LuaJitCache.declined(key); DECLINED_N.incrementAndGet(); return null; }
                    c = (LuaJitCompiled) MethodHandles.lookup().defineClass(bytes).getDeclaredConstructor().newInstance();
                    LuaJitCache.compiled(name, bytes);
                    COMPILED_N.incrementAndGet();
                }
                BY_KEY.put(key, c);
            }
            setJit(p, c);
            return c;
        } catch (Throwable t) {
            FAILED_N.incrementAndGet();
            try { setJit(p, NEVER); guard.fail(t); } catch (Throwable ignored) { /* never throws */ }
            return null;
        }
    }

    static int compiled() { return BY_KEY.size(); }

    // ---- self-check: three chunks, interpreted and compiled, on a fresh thread; a difference switches luaJit off ----

    private static final String[] CHECKS = {
        "local r, x = 0, 3 for i = 1, 7 do r = r + i * x - i % 3 + i / 2 end return r, 2 ^ x, -r, 'a' .. x",
        "local t = {} for i = 1, 20 do t[i] = i * i end local s = 0 for i = 1, #t do s = s + t[i] end t.n = s return #t, t.n, t[5]",
    };
    /** Only the tests run this one: an error in the game's interpreter is counted and logged by the game (static error list), which marks the boot as failed. */
    private static final String ERROR_CHECK = "local t = nil return t.x";
    private static final java.util.concurrent.ConcurrentHashMap<String, LuaJitCompiled> CHECK_BY_KEY = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean CHECKED = new java.util.concurrent.atomic.AtomicBoolean();
    static volatile String selfCheckResult = "not run";

    private static void selfCheckOnce() {
        if (CHECKED.compareAndSet(false, true) && !selfCheck(false)) { /* the guard is off: compiled classes are never entered again */ }
    }

    /** Runs the chunks interpreted (state NEVER) and compiled; any difference or throw switches the guard off with one log line. */
    static boolean selfCheck() { return selfCheck(false); }

    static boolean selfCheck(boolean withError) {
        if (zombie.core.Core.debug || LuaLoadGate.tracing) { selfCheckResult = "skipped (debugger or tracer)"; return true; }
        try {
            for (int i = 0; i < CHECKS.length + (withError ? 1 : 0); i++) {
                String src = i < CHECKS.length ? CHECKS[i] : ERROR_CHECK;
                Prototype plain = checkChunk(src), fast = checkChunk(src);
                setJit(plain.prototypes[0], NEVER);   // the body is entered by a call, which is where the hook sees it
                LuaJitCompiled c = quiet(fast.prototypes[0]);
                if (c == null) { selfCheckResult = "declined chunk " + i; Log.say("luaJit off: self-check chunk " + i + " was declined"); guard.off(); return false; }
                setJit(fast.prototypes[0], c);
                String a = runCheck(plain), b = runCheck(fast);
                if (i < CHECKS.length && a.startsWith("[false")) {   // both arms failing alike would pass the comparison
                    selfCheckResult = "chunk " + i + " failed";
                    Log.say("luaJit off: self-check chunk " + i + " failed: " + a);
                    guard.off();
                    return false;
                }
                if (!a.equals(b)) {
                    selfCheckResult = "differs in chunk " + i;
                    Log.say("luaJit off: self-check " + i + " differs:\n  interpreted " + a + "\n  compiled    " + b);
                    guard.off();
                    return false;
                }
            }
            selfCheckResult = "ok";
            return true;
        } catch (Throwable t) {
            selfCheckResult = "threw " + t;
            Log.say("luaJit off: self-check threw " + t);
            guard.off();
            return false;
        }
    }

    private static Prototype checkChunk(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader("local function main(...)\n" + src + "\nend\nreturn main()");
        return GameCompat.compile(r, "selfcheck", "selfcheck", null);
    }

    /** Compiles and defines without the cache, the counters or the key map's owners: a check class is not the game's. */
    private static LuaJitCompiled quiet(Prototype p) throws ReflectiveOperationException {
        String key = LuaJitCompiler.key(p);
        LuaJitCompiled c = CHECK_BY_KEY.get(key);
        if (c != null) return c;
        byte[] bytes = LuaJitCompiler.compile(p, LuaJitCompiler.className(key));
        if (bytes == null) return null;
        c = (LuaJitCompiled) MethodHandles.lookup().defineClass(bytes).getDeclaredConstructor().newInstance();
        CHECK_BY_KEY.put(key, c);   // not BY_KEY: the game's count and the cache hold only the game's classes
        return c;
    }

    private static String runCheck(Prototype p) {
        se.krka.kahlua.j2se.J2SEPlatform platform = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        se.krka.kahlua.vm.KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        KahluaThread th = new KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        return java.util.Arrays.deepToString(th.pcall(new se.krka.kahlua.vm.LuaClosure(p, env), new Object[0]));
    }

}

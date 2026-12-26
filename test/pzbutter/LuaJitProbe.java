package pzbutter;

import java.util.Arrays;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/** Loaded child-first by LuaJitTest: one loader for it, Kahlua, LuaJit and the rewritten KahluaThread. */
public final class LuaJitProbe {
    /** The program runs inside a function, so the JIT (entered when a call switches frames) sees its body. */
    public static String run(String source, boolean jit) throws Exception { return run(source, jit, 1); }

    public static String run(String source, boolean jit, int threshold) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        se.krka.kahlua.stdlib.CoroutineLib.register(platform, env);
        se.krka.kahlua.stdlib.StringLib.register(platform, env);
        exposeBody(platform, env);
        java.io.Reader r = new java.io.StringReader("local function main(...)\n" + source + "\nend\nreturn main()");
        Prototype p = GameCompat.compile(r, "t", "t", null);
        LuaJit.testSync = jit;
        LuaJit.threshold = threshold;
        LuaJit.guard.on = jit;
        KahluaThread th = new KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try { return Arrays.deepToString(th.pcall(new LuaClosure(p, env), new Object[0])); }
        finally { zombie.core.Core.debug = dbg; }
    }

    /** A Java object as the game gives Lua: its methods are LuaJavaInvokers, which refuse a wrong number of arguments. */
    public static final class Body {
        private double v = 50;
        public double get() { return v; }
        public void set(double x) { v = x; }
        public boolean isDead() { return false; }
        public String name(String prefix) { return prefix + v; }
        public double fail(double x) { throw new IllegalStateException("no " + x); }
    }

    static void exposeBody(J2SEPlatform platform, KahluaTable env) throws Exception {
        var converters = new se.krka.kahlua.converter.KahluaConverterManager();
        zombie.Lua.KahluaNumberConverter.install(converters);
        var exposer = new se.krka.kahlua.integration.expose.LuaJavaClassExposer(converters, platform, env);
        for (var m : Body.class.getDeclaredMethods()) exposer.exposeMethod(Body.class, m, env);
        env.rawset("body", new Body());
    }

    public static String selfCheck() {
        LuaJit.guard.on = true;
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try { return LuaJit.selfCheck(true) ? LuaJit.selfCheckResult : "failed: " + LuaJit.selfCheckResult; }
        finally { zombie.core.Core.debug = dbg; }
    }

    /** Plan lua-bake-cache task 5: the cache list names every function of the program (listed) or none; the loop calls f ten times. Returns compiled(). */
    public static int cachedEarly(boolean listed, int cachedThreshold) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        Prototype p = chunk("local function f(x) return x + 1 end local r = 0 for i = 1, 10 do r = f(r) end return r");
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("luajit-early");
        java.util.List<String> lines = new java.util.ArrayList<>(java.util.List.of("gen\tg"));
        if (listed) for (Prototype q : LuaBake.flatten(p)) lines.add("class\t" + LuaJitCompiler.className(LuaJitCompiler.key(q)));
        java.nio.file.Files.write(dir.resolve("luajit.list"), lines);
        LuaJitCache.reset();
        LuaJitCache.dir = dir;
        LuaJitCache.open(dir, "g");
        LuaJit.testSync = true;
        LuaJit.threshold = 1000;
        LuaJit.cachedThreshold = cachedThreshold;
        LuaJit.guard.on = true;
        KahluaThread th = thread(platform, env);
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try { th.pcall(new LuaClosure(p, env), new Object[0]); }
        finally { zombie.core.Core.debug = dbg; LuaJit.cachedThreshold = LuaJit.THRESHOLD; }
        return LuaJit.compiled();
    }

    public static int compiled() { return LuaJit.compiled(); }

    private static KahluaThread thread(J2SEPlatform platform, KahluaTable env) {
        KahluaThread th = new KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        return th;
    }

    private static Prototype chunk(String source) throws Exception {
        java.io.Reader r = new java.io.StringReader("local function main(...)\n" + source + "\nend\nreturn main()");
        return GameCompat.compile(r, "t", "t", null);
    }

    /** mode "debug" or "tracing": the observer is on, the JIT is armed with threshold 1; returns the result and leaves compiled() at 0 when nothing ran compiled. */
    public static String observed(String source, String mode) throws Exception {
        boolean dbg = zombie.core.Core.debug, tr = LuaLoadGate.tracing;
        try {
            zombie.core.Core.debug = mode.equals("debug");
            LuaLoadGate.tracing = mode.equals("tracing");
            return run(source, true, 1, mode.equals("debug"));
        } finally { zombie.core.Core.debug = dbg; LuaLoadGate.tracing = tr; }
    }

    private static String run(String source, boolean jit, int threshold, boolean keepDebug) throws Exception {
        if (!keepDebug) return run(source, jit, threshold);
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        LuaJit.testSync = jit; LuaJit.threshold = threshold; LuaJit.guard.on = jit;
        return Arrays.deepToString(thread(platform, env).pcall(new LuaClosure(chunk(source), env), new Object[0]));
    }

    /** One prototype called 2000 times, alternating between two threads; returns both result strings joined. */
    public static String twoThreads(boolean jit) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        LuaJit.testSync = jit; LuaJit.threshold = 3; LuaJit.guard.on = jit;
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try {
            Prototype p = chunk("local a = ... local s = 0 for i = 1, 5 do s = s + i * (a or 1) end return s");
            LuaClosure c = new LuaClosure(p, env);
            KahluaThread t1 = thread(platform, env), t2 = thread(platform, env);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 2000; i++) sb.append(Arrays.deepToString((i % 2 == 0 ? t1 : t2).pcall(c, new Object[]{(double) i})));
            return sb.toString();
        } finally { zombie.core.Core.debug = dbg; }
    }

    /** No testSync: after the threshold the background compile installs the function within 2 s. Returns "installed" or the stock results' mismatch. */
    public static String background() throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        LuaJit.testSync = false; LuaJit.threshold = 1000; LuaJit.guard.on = true;
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try {
            Prototype outer = chunk("local function f(x) return x + 1 end local r = 0 for i = 1, 1200 do r = f(r) end return r");
            Prototype f = outer.prototypes[0].prototypes[0];
            String res = Arrays.deepToString(thread(platform, env).pcall(new LuaClosure(outer, env), new Object[0]));
            if (!res.contains("1200")) return "wrong result " + res;
            for (int i = 0; i < 40 && !(LuaJit.jit(f) instanceof LuaJitCompiled); i++) Thread.sleep(50);
            return LuaJit.jit(f) instanceof LuaJitCompiled ? "installed" : "not installed: " + LuaJit.jit(f);
        } finally { zombie.core.Core.debug = dbg; }
    }

    /** Six prototypes whose compiled class throws LinkageError: five calls raise "luaJit internal error" and trip the guard, the sixth runs interpreted. */
    public static String internalErrors() throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        LuaJit.testSync = false; LuaJit.threshold = 1_000_000; LuaJit.guard.on = true; LuaJit.guard.rearm();
        boolean dbg = zombie.core.Core.debug;
        zombie.core.Core.debug = false;
        try {
            int raised = 0;
            String sixth = null;
            for (int k = 0; k < 6; k++) {
                Prototype outer = chunk("local function g() return " + (k + 1) + " end return g()");
                if (k < 5) LuaJit.setJit(outer.prototypes[0].prototypes[0], (LuaJitCompiled) (t, f) -> { throw new LinkageError("boom"); });
                String r = Arrays.deepToString(thread(platform, env).pcall(new LuaClosure(outer, env), new Object[0]));
                if (k < 5 && r.contains("luaJit internal error")) raised++;
                if (k == 5) sixth = r;
            }
            return raised + " raised, guard " + (LuaJit.guard.on ? "on" : "off") + ", sixth " + sixth;
        } finally { zombie.core.Core.debug = dbg; }
    }
}

package pzbutter;

import java.io.InputStream;

/** luaFrameKeep: Coroutine.callFrameStackClear stops nulling popped frames (setup() overwrites both fields on reuse), and real Lua still runs. */
public final class LuaFrameKeepTest {
    static void run() throws Exception {
        rewrites();
        runsRealLua();
        sameAsTheInterpreter();
        debugLocalsAsStock();
        System.out.println("ok luaFrameKeep");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] co = LuaFrameKeep.rewrite(FastTest.bytes("se/krka/kahlua/vm/Coroutine.class"), l);
        check(co != null && FastTransform.verifyError(co, l) == null, "Coroutine verifies");
        check(LuaFrameKeep.rewrite(co, l) == null, "twice: the body is no longer the stock two null stores, so another shape");
        check(LuaFrameKeep.rewrite(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l) == null, "another class");
        byte[] frame = LuaFrameKeep.rewriteFrame(FastTest.bytes(LuaFrameKeep.FRAME + ".class"), l);
        check(frame != null && FastTransform.verifyError(frame, l) == null, "LuaCallFrame verifies");
        check(LuaFrameKeep.rewriteFrame(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l) == null, "another class for the frame");
    }

    private static final class Woven extends ClassLoader {
        private final boolean coroutine, frame;

        Woven() { this(true, false); }

        Woven(boolean coroutine, boolean frame) { super(ClassLoader.getPlatformClassLoader()); this.coroutine = coroutine; this.frame = frame; }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (frame && name.equals("se.krka.kahlua.vm.LuaCallFrame")) b = LuaFrameKeep.rewriteFrame(b, ClassLoader.getSystemClassLoader());
                if (coroutine && name.equals("se.krka.kahlua.vm.Coroutine")) b = LuaFrameKeep.rewrite(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    private static void runsRealLua() throws Exception {
        // recursion pushes and pops many frames; the pcall'd error unwinds frames through the same path
        Object r = new Woven().loadClass("pzbutter.LuaDebugProbe").getMethod("runWithLibs", String.class).invoke(null,
            "local function f(n) if n == 0 then return 0 end return n + f(n - 1) end "
            + "local s = 0 for i = 1, 50 do s = s + f(20) end "
            + "local ok = pcall(function() local function g(d) if d == 0 then error('x') end return g(d - 1) end return g(10) end) "
            + "return s + (ok and 1 or 0) + f(3)");
        check(Double.valueOf(10506).equals(r), "the rewritten coroutine computes the same answer: " + r);
    }

    /** Notes what a script does; the answer is one text. */
    private static final String HEAD = "local log = {} local function out(...) for i = 1, select('#', ...) do log[#log + 1] = tostring((select(i, ...))) end log[#log + 1] = ';' end ", TAIL = " return table.concat(log, ',')";
    private static final String[] SCRIPTS = {
        // every number of arguments against every number of parameters, after a call that left values in the same slots
        "local function dirty(a, b, c, d, e, f) local x, y, z = 'x', 'y', 'z' return x .. y .. z end "
            + "local fs = { function() local p, q return p, q end, function(a) local p return a, p end, function(a, b, c) local p, q return a, b, c, p, q end, "
            + "function(...) local p return p, ... end, function(a, ...) local p, q return a, p, q, ... end, function(a, b, c, ...) local p return p, a, b, c, select('#', ...), ... end } "
            + "for i = 1, #fs do local f = fs[i] "
            + "dirty(1, 2, 3, 4, 5, 6) out(f()) dirty(1, 2, 3, 4, 5, 6) out(f(1)) dirty(1, 2, 3, 4, 5, 6) out(f(1, 'b')) dirty(1, 2, 3, 4, 5, 6) out(f(nil, 2, nil)) "
            + "dirty(1, 2, 3, 4, 5, 6) out(f(1, 2, 3, 4)) dirty(1, 2, 3, 4, 5, 6) out(f(1, nil, 3, nil, 5, nil)) out(f(f(f(1, 2), 3), 4, 5)) end",
        // coroutines that yield from nested calls, finish, fail, and are left half done
        "local function walk(n) if n == 0 then return 'end' end local got = coroutine.yield(n, n * 2) return tostring(got) .. walk(n - 1) end "
            + "for start = 0, 5 do local co = coroutine.create(function(a, ...) out('in', a, ...) return walk(a) end) "
            + "for step = 1, start + 2 do if coroutine.status(co) ~= 'dead' then out(coroutine.resume(co, start, step, 'x')) end end out(coroutine.status(co)) end "
            + "local bad = coroutine.create(function() local t = nil coroutine.yield(1) return t.x end) out(coroutine.resume(bad)) out((pcall(function() return coroutine.resume(bad) end))) out(coroutine.status(bad)) "
            + "local half = {} for i = 1, 40 do half[i] = coroutine.create(function() for k = 1, 9 do coroutine.yield(i * k) end end) out(coroutine.resume(half[i])) end for i = 1, 40, 7 do out(coroutine.resume(half[i])) end",
        // errors through many frames, then deep calls again in the frames they left
        "local function deep(n) if n == 0 then error('bottom') end return 1 + deep(n - 1) end local function sum(n) if n == 0 then return 0 end return n + sum(n - 1) end "
            + "local ns = { 1, 7, 60, 300 } for i = 1, 4 do local n = ns[i] out((pcall(deep, n))) out(sum(n)) out(pcall(sum, n)) end",
        // too deep: the same refusal, and the interpreter still works afterwards
        "local function forever(n) return 1 + forever(n + 1) end out((pcall(forever, 1))) local function sum(n) if n == 0 then return 0 end return n + sum(n - 1) end out(sum(200)) out((pcall(forever, 1))) out(sum(200))",
        // closures over slots that are used again, tail calls, calls back from Java
        "local made = {} for i = 1, 20 do local v = i * 3 made[i] = function(d) v = v + d return v end end for i = 1, 20 do out(made[i](i), made[i](1)) end "
            + "local function tail(n, acc) if n == 0 then return acc end return tail(n - 1, acc + n) end out(tail(500, 0)) "
            + "out((string.gsub('abcabc', 'b', function(m) return m .. m end)))",
    };

    /** Called in a Woven loader. */
    public static Object script(String source) throws Exception {
        var platform = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var env = platform.newTable();   // the built-in functions only: the rest of the library is a Lua file next to the game
        se.krka.kahlua.stdlib.BaseLib.register(env);
        se.krka.kahlua.stdlib.StringLib.register(platform, env);
        se.krka.kahlua.stdlib.CoroutineLib.register(platform, env);
        se.krka.kahlua.stdlib.TableLib.register(platform, env);
        var thread = new se.krka.kahlua.vm.KahluaThread(platform, env);
        thread.debugOwnerThread = Thread.currentThread();
        var caller = new se.krka.kahlua.integration.LuaCaller(new se.krka.kahlua.converter.KahluaConverterManager());
        Object[] r = caller.pcall(thread, se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring(source, "t", env), new Object[0]);
        return Boolean.TRUE.equals(r[0]) ? r[1] : "failed: " + r[1];
    }

    private static void sameAsTheInterpreter() throws Exception {
        for (int s = 0; s < SCRIPTS.length; s++) {
            String want = null;
            for (boolean[] side : new boolean[][] {{false, false}, {true, false}, {false, true}, {true, true}}) {
                Object got = new Woven(side[0], side[1]).loadClass(LuaFrameKeepTest.class.getName()).getMethod("script", String.class).invoke(null, HEAD + SCRIPTS[s] + TAIL);
                if (want == null) { want = String.valueOf(got); check(want.length() > 20 && !want.startsWith("failed"), "script " + s + " runs in the game's interpreter: " + want); }
                check(want.equals(got), "script " + s + " with coroutine " + side[0] + " frame " + side[1] + ": " + got + " instead of " + want);
            }
        }
    }

    /** The outlined debug tail of setup() against the game's own setup(): same local names, same count, for the same prototype. */
    private static void debugLocalsAsStock() throws Exception {
        var platform = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var thread = new se.krka.kahlua.vm.KahluaThread(platform, platform.newTable());
        var setup = se.krka.kahlua.vm.LuaCallFrame.class.getDeclaredMethod("setup", se.krka.kahlua.vm.LuaClosure.class,
            se.krka.kahlua.vm.JavaFunction.class, int.class, int.class, int.class, boolean.class, boolean.class);
        setup.setAccessible(true);
        var proto = se.krka.kahlua.luaj.compiler.LuaCompiler.loadstring("return 1", "t", platform.newTable());
        var p = proto.prototype;
        p.lines = new int[] {5};
        p.locvarlines = new int[] {1, 5, 9, 0, 2};
        p.locvars = new String[] {"a", "b", "c", "d", "e"};
        var oldThread = zombie.Lua.LuaManager.thread;
        boolean oldDebug = zombie.core.Core.debug;
        try {
            zombie.Lua.LuaManager.thread = thread;
            var stock = new se.krka.kahlua.vm.LuaCallFrame(thread.getCurrentCoroutine());
            var ours = new se.krka.kahlua.vm.LuaCallFrame(thread.getCurrentCoroutine());
            zombie.core.Core.debug = true;
            setup.invoke(stock, proto, null, 0, 0, 4, true, false);
            zombie.core.Core.debug = false;   // ours: the fields only, then the outlined tail by hand
            setup.invoke(ours, proto, null, 0, 0, 4, true, false);
            LuaFrameKeep.setupDebug(ours, 0, 4);
            check(stock.localVarNames.equals(ours.localVarNames) && stock.localsAssigned == ours.localsAssigned,
                "debug locals of setup(): " + ours.localVarNames + " instead of " + stock.localVarNames);
        } finally {
            zombie.Lua.LuaManager.thread = oldThread;
            zombie.core.Core.debug = oldDebug;
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("luaFrameKeep: " + what); }
}

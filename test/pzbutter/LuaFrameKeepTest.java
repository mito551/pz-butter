package pzbutter;

import java.io.InputStream;

/** luaFrameKeep: Coroutine.callFrameStackClear stops nulling popped frames (setup() overwrites both fields on reuse), and real Lua still runs. */
final class LuaFrameKeepTest {
    static void run() throws Exception {
        rewrites();
        runsRealLua();
        System.out.println("ok luaFrameKeep");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] co = LuaFrameKeep.rewrite(FastTest.bytes("se/krka/kahlua/vm/Coroutine.class"), l);
        check(co != null && FastTransform.verifyError(co, l) == null, "Coroutine verifies");
        check(LuaFrameKeep.rewrite(co, l) == null, "twice: the body is no longer the stock two null stores, so another shape");
        check(LuaFrameKeep.rewrite(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l) == null, "another class");
    }

    private static final class Woven extends ClassLoader {
        Woven() { super(ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (name.equals("se.krka.kahlua.vm.Coroutine")) b = LuaFrameKeep.rewrite(b, ClassLoader.getSystemClassLoader());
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

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("luaFrameKeep: " + what); }
}

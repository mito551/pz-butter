package pzbutter;

import java.io.InputStream;

/** devLuaOpCensus: real Lua on the rewritten interpreter; only instructions next to each other in one function make a pair. */
final class LuaOpCensusTest {
    static void run() throws Exception {
        rewrites();
        countsARealRun();
        System.out.println("ok luaOpCensus");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] vm = LuaOpCensus.rewrite(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l);
        check(vm != null && FastTransform.verifyError(vm, l) == null, "the interpreter verifies");
        byte[] throttled = LuaErrorThrottle.rewriteThread(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l);
        byte[] both = LuaOpCensus.rewrite(throttled, l);
        check(both != null && FastTransform.verifyError(both, l) == null, "after luaErrorThrottle's rewrite of the same class");
        check(LuaOpCensus.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    /** Everything outside the JDK loads again here, apart from the other tests' copies, with the interpreter's bytes rewritten. */
    private static final class Woven extends ClassLoader {
        Woven() { super(ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (name.equals("se.krka.kahlua.vm.KahluaThread")) b = LuaOpCensus.rewrite(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    private static void countsARealRun() throws Exception {
        // f: GETUPVAL-free straight line; the call from the loop puts RETURN and the caller's next instruction in different functions
        String report = (String) new Woven().loadClass("pzbutter.LuaOpProbe").getMethod("run", String.class)
            .invoke(null, "local t = {a={b=1}} local function f() return t.a.b end for i=1,100 do local x = f() end");
        check(line(report, "GETTABLE GETTABLE") == 100, "t.a.b is two adjacent GETTABLEs, 100 times:\n" + report);
        check(line(report, "GETUPVAL GETTABLE") == 100, "then the upvalue load before them:\n" + report);
        check(line(report, "RETURN FORLOOP") == 0 && line(report, "CALL GETUPVAL") == 0, "no pair across two functions:\n" + report);
        check(line(report, "FORLOOP MOVE") == 0 || line(report, "FORLOOP MOVE") <= 1, "a backward jump is not adjacency:\n" + report);
        check(line(report, "GETTABLE") == 200, "single counts:\n" + report);
    }

    private static long line(String report, String key) {
        for (String l : report.split("\n")) if (l.startsWith(key + "\t")) return Long.parseLong(l.split("\t")[1]);
        return 0;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("luaOpCensus: " + what); }
}

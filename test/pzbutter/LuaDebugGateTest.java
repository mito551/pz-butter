package pzbutter;

import java.io.InputStream;

/** fastDebugLua: the interpreter loop reads LuaDebugGate.bp in place of Core.debug, the flag follows the breakpoint maps, and real Lua still runs. */
final class LuaDebugGateTest {
    static void run() throws Exception {
        rewrites();
        flagFollowsMaps();
        runsRealLua();
        System.out.println("ok fastDebugLua");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] vm = LuaDebugGate.rewrite(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l);
        check(vm != null && FastTransform.verifyError(vm, l) == null, "the interpreter verifies");
        byte[] throttled = LuaErrorThrottle.rewriteThread(FastTest.bytes("se/krka/kahlua/vm/KahluaThread.class"), l);
        byte[] both = LuaDebugGate.rewrite(throttled, l);
        check(both != null && FastTransform.verifyError(both, l) == null, "after luaErrorThrottle's rewrite of the same class");
        check(LuaDebugGate.rewrite(vm, l) == null, "twice: no Core.debug left to rewrite, so another shape");
        check(LuaDebugGate.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void flagFollowsMaps() throws Exception {
        Object thread = LuaGateTest.bareThread();
        LuaGateTest.setMap(thread, "breakpointMap", new java.util.HashMap<>());
        LuaGateTest.setMap(thread, "breakpointDataMap", new java.util.HashMap<>());
        LuaGateTest.setMap(thread, "breakpointReadDataMap", new java.util.HashMap<>());
        LuaDebugGate.refresh(thread);
        check(!LuaDebugGate.bp, "empty maps: off");
        java.util.Map<String, java.util.ArrayList<Long>> lines = new java.util.HashMap<>();
        lines.put("x.lua", new java.util.ArrayList<>(java.util.List.of(3L)));
        LuaGateTest.setMap(thread, "breakpointMap", lines);
        LuaDebugGate.refresh(thread);
        check(LuaDebugGate.bp, "a line breakpoint: on");
        LuaGateTest.setMap(thread, "breakpointMap", new java.util.HashMap<>());
        LuaDebugGate.refresh(thread);
        check(!LuaDebugGate.bp, "cleared: off again");
        LuaDebugGate.refresh("not a thread");
        check(LuaDebugGate.bp, "unreadable thread: stays on, the stock debugger path");
        LuaDebugGate.bp = false;
    }

    private static final class Woven extends ClassLoader {
        Woven() { super(ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (name.equals("se.krka.kahlua.vm.KahluaThread")) b = LuaDebugGate.rewrite(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    private static void runsRealLua() throws Exception {
        Object r = new Woven().loadClass("pzbutter.LuaDebugProbe").getMethod("run", String.class)
            .invoke(null, "local n = 0 for i=1,1000 do n = n + i end return n");
        check(Double.valueOf(500500).equals(r), "the rewritten interpreter computes the same answer: " + r);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("fastDebugLua: " + what); }
}

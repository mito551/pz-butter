package pzbutter;

import java.io.InputStream;

/** luaLoadPrefilter: real Lua on the rewritten interpreter, handlers called the way the rewritten Event.trigger calls them. */
final class LuaLoadGateTest {
    static void run() throws Exception {
        rewrites();
        new Woven().loadClass("pzbutter.LuaLoadProbe").getMethod("run").invoke(null);
        System.out.println("ok luaLoadPrefilter");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(LuaLoadGate.THREAD + ".class");
        byte[] vm = LuaLoadGate.rewriteThread(stock, l);
        check(vm != null && FastTransform.verifyError(vm, l) == null, "the interpreter verifies");
        byte[] both = LuaLoadGate.rewriteThread(LuaErrorThrottle.rewriteThread(stock, l), l);
        check(both != null && FastTransform.verifyError(both, l) == null, "after luaErrorThrottle's rewrite of the same class");
        // devLuaOpCensus hooks the same switch: both, in either order
        if (!SelfTest.lean) for (byte[] two : new byte[][] {LuaLoadGate.rewriteThread(LuaOpCensus.rewrite(stock, l), l), LuaOpCensus.rewrite(vm, l)})
            check(two != null && FastTransform.verifyError(two, l) == null, "the interpreter verifies with devLuaOpCensus too");
        byte[] event = FastTest.bytes(LuaRewrites.EVENT + ".class");
        for (byte[] in : new byte[][] {event, LuaRewrites.eventFast(event, l)}) {
            byte[] out = LuaLoadGate.rewriteEvent(in, l);
            check(out != null && FastTransform.verifyError(out, l) == null, "Event verifies, alone and after luaEventDispatchFast");
        }
        check(LuaLoadGate.rewriteThread(FastTest.bytes("zombie/GameWindow.class"), l) == null && LuaLoadGate.rewriteEvent(stock, l) == null, "another class");
        LuaLoadGate.guard.on = false;
    }

    /** Everything outside the JDK loads again here, with the interpreter's bytes rewritten. */
    private static final class Woven extends ClassLoader {
        Woven() { super(ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (name.equals("se.krka.kahlua.vm.KahluaThread")) b = LuaLoadGate.rewriteThread(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

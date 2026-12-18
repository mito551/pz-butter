package pzbutter;

import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

/** Loaded child-first by LuaDebugGateTest, so it and the rewritten interpreter are one loader's classes. */
public final class LuaDebugProbe {
    public static Object run(String source) throws Exception { return run(source, false); }

    /** With the base library (pcall, error ...), for scripts that unwind frames through an error. */
    public static Object runWithLibs(String source) throws Exception { return run(source, true); }

    private static Object run(String source, boolean libs) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        if (libs) se.krka.kahlua.stdlib.BaseLib.register(env);
        KahluaThread thread = new KahluaThread(platform, env);
        thread.debugOwnerThread = Thread.currentThread();
        LuaCaller caller = new LuaCaller(new KahluaConverterManager());
        Object[] r = caller.pcall(thread, LuaCompiler.loadstring(source, "t", env), new Object[0]);
        if (!Boolean.TRUE.equals(r[0])) throw new AssertionError(java.util.Arrays.toString(r));
        return r[1];
    }
}

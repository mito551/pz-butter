package pzbutter;

import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

/** Loaded child-first by LuaOpCensusTest, so it, Kahlua and LuaOpCensus are one loader's classes. */
public final class LuaOpProbe {
    public static String run(String source) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();   // no stdlib: the script uses none
        KahluaThread thread = new KahluaThread(platform, env);
        thread.debugOwnerThread = Thread.currentThread();
        LuaCaller caller = new LuaCaller(new KahluaConverterManager());
        LuaOpCensus.reset();
        Object[] r = caller.pcall(thread, LuaCompiler.loadstring(source, "t", env), new Object[0]);
        if (!Boolean.TRUE.equals(r[0])) throw new AssertionError(java.util.Arrays.toString(r));
        return LuaOpCensus.report();
    }
}

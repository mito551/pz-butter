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
        java.io.Reader r = new java.io.StringReader("local function main(...)\n" + source + "\nend\nreturn main()");
        Prototype p = org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, "t", "t");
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

    public static int compiled() { return LuaJit.compiled(); }
}

package pzbutter;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HashMap;

import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaThread;

/**
 * Plan 29 Task 2 Step 6. 10 M Lua calls of getGameTime() from a Lua loop: the stock reflective invoker against LuaGlobals.Getter.
 * Prints ns/call and bytes allocated per call (median of 5 runs after warm-up), and the loop alone as the baseline.
 * Run: ./bench.sh . globals
 */
public final class LuaGlobalsBench {
    static final int CALLS = 10_000_000;
    static final com.sun.management.ThreadMXBean TMX = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    record Result(double ns, double bytes) {}

    static Result run(boolean fast, String body) throws Exception {
        KahluaTableImpl env = new KahluaTableImpl(new HashMap<>());
        KahluaThread kt = new KahluaThread(J2SEPlatform.getInstance(), env);
        kt.debugOwnerThread = Thread.currentThread();
        LuaJavaClassExposer ex = new LuaJavaClassExposer(new KahluaConverterManager(), J2SEPlatform.getInstance(), env);
        Class<?> go = Class.forName("zombie.Lua.LuaManager$GlobalObject");
        ex.exposeGlobalObjectFunction(env, go.getDeclaredConstructor().newInstance(), go.getMethod("getGameTime"), "getGameTime");
        if (fast) LuaGlobals.install(env, true);
        LuaCaller caller = new LuaCaller(new KahluaConverterManager());
        Object chunk = LuaCompiler.loadstring("local n = ...\nlocal x\nfor i = 1, n do " + body + " end\nreturn x", "b", env);
        long id = Thread.currentThread().threadId();
        long a0 = TMX.getThreadAllocatedBytes(id), t0 = System.nanoTime();
        caller.pcall(kt, chunk, (Object) Double.valueOf(CALLS));
        long t1 = System.nanoTime(), a1 = TMX.getThreadAllocatedBytes(id);
        return new Result((t1 - t0) / (double) CALLS, (a1 - a0) / (double) CALLS);
    }

    static Result median(boolean fast, String body) throws Exception {
        for (int i = 0; i < 3; i++) run(fast, body);   // warm-up
        Result[] r = new Result[5];
        for (int i = 0; i < r.length; i++) r[i] = run(fast, body);
        Arrays.sort(r, (p, q) -> Double.compare(p.ns, q.ns));
        return r[2];
    }

    public static void main(String[] args) throws Exception {
        Result loop = median(false, "x = i");
        Result stock = median(false, "x = getGameTime()");
        Result fast = median(true, "x = getGameTime()");
        System.out.printf("loop only      %7.1f ns/iter  %7.1f B/iter%n", loop.ns, loop.bytes);
        System.out.printf("stock invoker  %7.1f ns/call  %7.1f B/call  (loop included)%n", stock.ns, stock.bytes);
        System.out.printf("Getter         %7.1f ns/call  %7.1f B/call  (loop included)%n", fast.ns, fast.bytes);
        System.out.printf("net of the loop: stock %.1f ns, Getter %.1f ns, %.1f %% less%n", stock.ns - loop.ns, fast.ns - loop.ns,
            100.0 * (stock.ns - fast.ns) / (stock.ns - loop.ns));
    }
}

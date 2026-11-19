import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.*;
import java.util.Arrays;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;

/**
 * Per-call cost of the PZB_GS_Runtime wrapper under the game's Kahlua.
 * gsStressUpdate is an exact-arity Lua stub: the real Java crossing is identical
 * for every variant (fixed 9-arg signature), so the measured delta is the wrapper.
 * Each scenario gets a fresh Kahlua environment: 9 boxed Doubles per call would
 * otherwise leave GC debt that the next scenario pays.
 * Each scenario runs in its own JVM (run.sh loops): Kahlua interpreter JIT
 * profiles otherwise leak across phases and invert the numbers.
 * Args: <patch .lua> <enabled|disabled|fallback> [calls per round, default 100000]
 */
public class BenchGSL {
    static final String PRE =
        "function require() end\n" +
        "gsRet = true\n" +
        "gsStressUpdate = function(p, e, a, b, c, d, f, g, h) return gsRet end\n" +
        "origCount = 0\n" +
        "function benchSetup(enabled)\n" +
        "    local R = { primed = true,\n" +
        "        baseline = { StressDecrease = 1, StressFromSoundsMultiplier = 2, StressFromDiscomfort = 3, StressFromHemophobic = 4 },\n" +
        "        options = enabled and { Enabled = true, SoundStressMultiplier = 5, HemophobicStressMultiplier = 6, DiscomfortStressMultiplier = 7 }\n" +
        "            or { Enabled = false } }\n" +
        "    R.updatePlayer = function(p) origCount = origCount + 1 end\n" +
        "    GradualStress = { Runtime = R }\n" +
        "    origCount = 0\n" +
        "end\n" +
        "GSU, P = nil, {}\n" +
        "function benchRun(n) local u, p = GSU, P for i = 1, n do u(p) end end\n";

    public static void main(String[] a) throws Exception {
        String patch = Files.readString(Path.of(a[0]));
        int n = a.length > 2 ? Integer.parseInt(a[2]) : 100_000;
        Object[][] scn = { { "enabled", Boolean.TRUE, Boolean.TRUE }, { "disabled", Boolean.FALSE, Boolean.TRUE },
            { "fallback", Boolean.TRUE, Boolean.FALSE } };
        Object[] s = null;
        for (Object[] c : scn) if (c[0].equals(a[1])) s = c;
        if (s == null) throw new IllegalArgumentException(a[1]);
        {
            KahluaTable env = J2SEPlatform.getInstance().newEnvironment();
            KahluaThread kt = new KahluaThread(J2SEPlatform.getInstance(), env);
            java.lang.reflect.Field f = KahluaThread.class.getDeclaredField("debugOwnerThread");
            f.setAccessible(true); f.set(kt, Thread.currentThread());
            LuaCaller caller = new LuaCaller(new KahluaConverterManager());
            Object[] r = caller.pcall(kt, LuaCompiler.loadstring(PRE, "pre", env), new Object[0]);
            if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException(Arrays.toString(r));
            env.rawset("gsRet", s[2]);
            r = caller.pcall(kt, env.rawget("benchSetup"), new Object[] { s[1] });
            if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException(Arrays.toString(r));
            r = caller.pcall(kt, LuaCompiler.loadstring(patch, a[0], env), new Object[0]);   // install-once guard: fresh R each scenario
            if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException(Arrays.toString(r));
            r = caller.pcall(kt, LuaCompiler.loadstring("GSU = GradualStress.Runtime.updatePlayer", "grab", env), new Object[0]);
            if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException(Arrays.toString(r));
            double[] ns = new double[15];
            ThreadMXBean mx = ManagementFactory.getThreadMXBean();
            for (int round = -15; round < 15; round++) {
                long t0 = mx.getCurrentThreadCpuTime();
                r = caller.pcall(kt, env.rawget("benchRun"), new Object[] { Double.valueOf(n) });
                if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException(Arrays.toString(r));
                if (round >= 0) ns[round] = (mx.getCurrentThreadCpuTime() - t0) / (double) n;
            }
            Arrays.sort(ns);
            r = caller.pcall(kt, LuaCompiler.loadstring("return origCount", "count", env), new Object[0]);
            System.out.printf("%s: median %.0f ns/call (min %.0f, max %.0f), origCount=%s%n",
                s[0], ns[7], ns[0], ns[14], r[1]);
        }
    }
}
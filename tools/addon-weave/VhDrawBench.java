package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;

/** Woven microbenchmark for C1: SoftBody.uniforms on zero draws (zombies, players), gate off vs on. `build_jar.sh bench`. */
final class VhDrawBench {
    static final int N = 2_000_000, RUNS = 9;

    public static void main(String[] a) throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        Class<?> sb = Class.forName("wt.immersive.SoftBody");
        me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", VhDrawBench.class.getClassLoader());
        MethodHandle u = MethodHandles.lookup().findStatic(sb, "uniforms", MethodType.methodType(void.class, Object.class, Object.class, int.class));
        VhWeaveTest.Prog p = new VhWeaveTest.Prog();
        Object draws = new Object();
        for (int i = 0; i < 3000; i++) u.invokeExact((Object) p, draws, i & 63);   // prove
        double[] off = new double[RUNS], on = new double[RUNS];
        for (int r = 0; r < RUNS + 2; r++) {
            VhState.DrawGate.gate.on = false; double t0 = run(u, p, draws);
            VhState.DrawGate.gate.on = true;  double t1 = run(u, p, draws);
            if (r >= 2) { off[r - 2] = t0; on[r - 2] = t1; }
        }
        Arrays.sort(off); Arrays.sort(on);
        System.out.printf("zero draw  original %.1f ns/call (min %.1f max %.1f)   C1 %.1f ns/call (min %.1f max %.1f)   proven=%b%n",
                off[RUNS / 2], off[0], off[RUNS - 1], on[RUNS / 2], on[0], on[RUNS - 1], VhState.DrawGate.check.proven());
    }

    static double run(MethodHandle u, Object p, Object draws) throws Throwable {
        long t = System.nanoTime();
        for (int i = 0; i < N; i++) u.invokeExact(p, draws, i & 63);
        return (System.nanoTime() - t) / (double) N;
    }
}

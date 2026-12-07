package pzbutter;

import java.io.InputStream;
import java.util.Arrays;

/**
 * luaSuperOps microbenchmark (the offline decision signal; the in-game A/B only has to show "no loss").
 * Run (after ./build.sh): java -cp build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar pzbutter.LuaSuperOpsBench <arm> <workload> [warmSeconds] [rounds] [n]
 * arm: stock (the game's interpreter), woven (rewritten, nothing fused), fused (rewritten, every pair fused), jit (luaJit, no fusing), jit+fused. workload: W1 UI-like, W2 world-like, W3 census mix.
 * One JVM per arm and workload (no shared JIT profile); tools/lsbench.sh runs the arms alternately, 3 JVMs each.
 * Prints: arm workload median_ms rounds... result. Run only while no game runs: it uses every core's worth of JIT threads.
 */
public final class LuaSuperOpsBench {
    private LuaSuperOpsBench() {}

    private static final class Woven extends ClassLoader {
        final boolean rewrite, jit, fuse;
        Woven(boolean rewrite, boolean jit, boolean fuse) { super(ClassLoader.getPlatformClassLoader()); this.rewrite = rewrite; this.jit = jit; this.fuse = fuse; }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                byte[] b = in.readAllBytes();
                if (rewrite && name.equals("se.krka.kahlua.vm.KahluaThread")) {
                    ClassLoader l = ClassLoader.getSystemClassLoader();
                    String c = System.getProperty("pzb.chain", "lg+et+so");   // arms x:<parts>: which rewrites the interpreter gets (lg LuaLoadGate, et ErrorThrottle, so SuperOps)
                    if (c.contains("lg")) b = LuaLoadGate.rewriteThread(b, l);
                    if (c.contains("et")) b = LuaErrorThrottle.rewriteThread(b, l);
                    if (c.contains("so") && (fuse || !jit)) b = LuaSuperOps.rewrite(b, l);
                    if (jit) b = LuaJitRewrite.thread(b, l);
                } else if (jit && name.equals(LuaJitRewrite.PROTO.replace('/', '.'))) b = LuaJitRewrite.prototype(b, ClassLoader.getSystemClassLoader());
                return defineClass(name, b, 0, b.length);
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }

    public static void main(String[] a) throws Exception {
        String arm = a[0], label = arm, workload = a[1];
        int warm = a.length > 2 ? Integer.parseInt(a[2]) : 20, rounds = a.length > 3 ? Integer.parseInt(a[3]) : 9, n = a.length > 4 ? Integer.parseInt(a[4]) : 20_000;
        boolean xf = arm.startsWith("xf:");   // like x:, but the code is fused too (xf:so is stock plus fused pairs, no gate or throttle)
        if (arm.startsWith("x:") || xf) { System.setProperty("pzb.chain", arm.substring(xf ? 3 : 2)); arm = "woven"; }
        boolean jit = arm.startsWith("jit"), fused = xf || arm.equals("fused") || arm.equals("jit+fused");
        System.setProperty("pzb.jit", String.valueOf(jit));
        Woven w = new Woven(!arm.equals("stock"), jit, fused);
        long[] r = (long[]) w.loadClass("pzbutter.LuaSuperOpsBenchRun").getMethod("run", String.class, int.class, int.class, int.class, int.class)
            .invoke(null, workload, fused ? LuaSuperOps.ALL : 0, warm * 1000, rounds, n);
        long[] ns = Arrays.copyOf(r, rounds);
        Arrays.sort(ns);
        System.out.printf("%s %s median_ms %.2f rounds_ms %s result %d%n", label, workload, ns[rounds / 2] / 1e6,
            Arrays.stream(Arrays.copyOf(r, rounds)).mapToObj(x -> String.format("%.1f", x / 1e6)).toList(), r[rounds]);
    }
}

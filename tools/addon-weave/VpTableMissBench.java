package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.LinkedHashMap;
import se.krka.kahlua.j2se.KahluaTableImpl;

/** F-028: ns per read of the installed Viewpoint's TableReads.rawget, as shipped and rewritten; half the reads miss and go to the metatable, as for an object's methods. */
final class VpTableMissBench {
    public interface Read { Object rawget(KahluaTableImpl t, Object key); }

    public static void main(String[] a) throws Throwable {
        ClassLoader l = VpTableMissBench.class.getClassLoader();
        byte[] in;
        try (var s = l.getResourceAsStream(VpTableMiss.CLS + ".class")) { in = s.readAllBytes(); }
        boolean ours = a[0].equals("ours");
        byte[] use = ours ? VpTableMiss.rewrite(in, l) : in;
        Class<?> c = new ClassLoader(l) { Class<?> make() { return defineClass(null, use, 0, use.length); } }.make();
        MethodHandle h = MethodHandles.lookup().findStatic(c, "rawget", MethodType.methodType(Object.class, KahluaTableImpl.class, Object.class));
        Read r = java.lang.invoke.MethodHandleProxies.asInterfaceInstance(Read.class, h);
        int tables = a.length > 1 ? Integer.parseInt(a[1]) : 256;   // a power of two; many = out of the processor's cache
        KahluaTableImpl[] ts = new KahluaTableImpl[tables];
        KahluaTableImpl meta = new KahluaTableImpl(new LinkedHashMap<>());
        String[] own = new String[16], shared = new String[16];
        for (int i = 0; i < 16; i++) { own[i] = "field" + i; shared[i] = "method" + i; meta.rawset(shared[i], i); }
        for (int t = 0; t < ts.length; t++) { ts[t] = new KahluaTableImpl(new LinkedHashMap<>()); for (String k : own) ts[t].rawset(k, t); ts[t].setMetatable(meta); }
        double[] ns = new double[9];
        int sum = 0;
        for (int round = -6; round < ns.length; round++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < 20_000_000; i++) if (r.rawget(ts[i * 7919 & tables - 1], (i & 1) == 0 ? own[i >> 1 & 15] : shared[i >> 1 & 15]) != null) sum++;
            if (round >= 0) ns[round] = (System.nanoTime() - t0) / 2e7;
        }
        java.util.Arrays.sort(ns);
        System.out.printf("%s %.2f ns a read (%.2f to %.2f) %d%n", a[0], ns[4], ns[0], ns[8], sum);
    }
}

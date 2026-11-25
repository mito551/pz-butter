package pzbutter;

import zombie.iso.objects.ObjectRenderEffects;

/**
 * Plan 32 windGate benchmark: (a) WindGate.gate per call with both pools calm, both windy and mixed (the cost added to each isObjectRenderLayer_*
 * call); (b) WindGate.observe per tick over the 90 pool entries. Median of 7 runs after 3 warm-up runs, ns per call. Run: ./bench.sh . windgate
 */
public final class WindGateBench {
    private WindGateBench() {}

    static sun.misc.Unsafe unsafe() throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    public static void main(String[] args) throws Exception {
        var u = unsafe();
        ObjectRenderEffects[] fx = new ObjectRenderEffects[90];
        WindGate.reset();
        WindGate.guard.on = true;
        for (int i = 0; i < fx.length; i++) fx[i] = (ObjectRenderEffects) u.allocateInstance(ObjectRenderEffects.class);
        WindGate.registerPools(java.util.Arrays.asList(fx).subList(0, 45), java.util.Arrays.asList(fx).subList(45, 90));
        WindGate.invalidate = () -> {};
        ObjectRenderEffects dynamic = (ObjectRenderEffects) u.allocateInstance(ObjectRenderEffects.class);
        int n = 5_000_000;
        System.out.println("scenario                         ns/call");
        for (String mode : new String[] {"calm", "windy", "mixed"}) {
            WindGate.reset();
            WindGate.guard.on = true;
            WindGate.registerPools(java.util.Arrays.asList(fx).subList(0, 45), java.util.Arrays.asList(fx).subList(45, 90));
            WindGate.invalidate = () -> {};
            if (!mode.equals("windy")) for (int i = 0; i < 180; i++) WindGate.observe();
            if (mode.equals("mixed")) { fx[50].x1 = 1; WindGate.observe(); }   // pool 1 windy, pool 0 calm
            double[] ns = new double[7];
            long sink = 0;
            for (int run = -3; run < 7; run++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) sink += WindGate.gate(i % 7 == 0 ? dynamic : fx[i % 90]) == null ? 1 : 0;
                double dt = (System.nanoTime() - t0) / (double) n;
                if (run >= 0) ns[run] = dt;
            }
            java.util.Arrays.sort(ns);
            System.out.printf("gate %-6s (sink %d)        %7.2f%n", mode, sink, ns[3]);
            fx[50].x1 = 0;
        }
        WindGate.reset();
        WindGate.guard.on = true;
        WindGate.registerPools(java.util.Arrays.asList(fx).subList(0, 45), java.util.Arrays.asList(fx).subList(45, 90));
        double[] ns = new double[7];
        int ticks = 200_000;
        for (int run = -3; run < 7; run++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < ticks; i++) WindGate.observe();
            double dt = (System.nanoTime() - t0) / (double) ticks;
            if (run >= 0) ns[run] = dt;
        }
        java.util.Arrays.sort(ns);
        System.out.printf("observe per tick (90 entries)    %7.2f%n", ns[3]);
    }
}

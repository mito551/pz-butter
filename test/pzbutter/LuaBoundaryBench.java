package pzbutter;

import java.util.Arrays;

/**
 * Median ns per {@link LuaBoundary#count} call, and per LuaTiming call enter/exit pair.
 * Run (after ./build.sh): java -cp build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar pzbutter.LuaBoundaryBench
 * A/B: 9 rounds of 20,000,000 count calls over 300 distinct objects, a frameEnd every 2000 calls, guard off and on.
 * C/D: 9 rounds of 5,000,000 LuaTiming call pairs at level full and at level deep (one call in 16 sampled).
 */
public final class LuaBoundaryBench {
    private LuaBoundaryBench() {}

    static long round(Object[] callers, int n, boolean on) {
        LuaBoundary.resetForTest();
        LuaBoundary.guard.on = on;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            LuaBoundary.count(callers[i % callers.length]);
            if ((i % 2000) == 1999) LuaBoundary.frameEnd();
        }
        LuaBoundary.frameEnd();
        long elapsed = System.nanoTime() - t0;
        LuaBoundary.resetForTest();
        return elapsed;
    }

    static long pairRound(int n, int level) {
        Thread main = FrameClock.mainThread;
        int old = Telemetry.level;
        FrameClock.mainThread = Thread.currentThread();
        Telemetry.level = level;
        LuaTiming.resetForTest();
        Object fn = closure();
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            LuaTiming.callEnter(fn, false);
            LuaTiming.callExit();
        }
        long elapsed = System.nanoTime() - t0;
        LuaTiming.resetForTest();
        FrameClock.mainThread = main;
        Telemetry.level = old;
        return elapsed;
    }

    static Object closure() {
        se.krka.kahlua.vm.Prototype p = new se.krka.kahlua.vm.Prototype();
        p.filename = "media/lua/client/Bench.lua";
        p.file = p.filename;
        p.lines = new int[] {1};
        return new se.krka.kahlua.vm.LuaClosure(p, new se.krka.kahlua.j2se.KahluaTableImpl(new java.util.HashMap<>()));
    }

    static double median(long[] r, long calls) {
        Arrays.sort(r);
        return r[r.length / 2] / (double) calls;
    }

    public static void main(String[] a) {
        Object[] callers = new Object[300];
        for (int i = 0; i < callers.length; i++) callers[i] = new Object();
        for (int i = 0; i < 3; i++) {
            round(callers, 2_000_000, false);
            round(callers, 2_000_000, true);
            pairRound(500_000, 2);
            pairRound(500_000, 3);
        }
        long[] off = new long[9];
        long[] on = new long[9];
        long[] full = new long[9];
        long[] deep = new long[9];
        for (int i = 0; i < off.length; i++) {
            off[i] = round(callers, 20_000_000, false);
            on[i] = round(callers, 20_000_000, true);
            full[i] = pairRound(5_000_000, 2);
            deep[i] = pairRound(5_000_000, 3);
        }
        System.out.printf("guard off %.3f ns/call%n", median(off, 20_000_000));
        System.out.printf("guard on  %.3f ns/call%n", median(on, 20_000_000));
        System.out.printf("call pair full %.3f ns%n", median(full, 5_000_000));
        System.out.printf("call pair deep %.3f ns%n", median(deep, 5_000_000));
    }
}

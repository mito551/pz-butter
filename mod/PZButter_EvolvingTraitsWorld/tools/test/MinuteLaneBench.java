import etw.perf.Tick;

/**
 * ETW-3 shared microbench: lane mechanics only (no Lua calls). Measures per-tick cost of the
 * drain machinery in four cadences; the Lua call itself costs the same for every variant.
 * Run: java -cp tools/java/out:<game>/projectzomboid.jar tools/test/MinuteLaneBench.java
 */
public class MinuteLaneBench {
    static int served;

    static void cadence(String name, Runnable perTick, int ticks) {
        final int WARMUP = 2, RUNS = 7;
        for (int w = 0; w < WARMUP; w++) { for (int i = 0; i < ticks; i++) perTick.run(); }
        long[] runs = new long[RUNS];
        for (int r = 0; r < RUNS; r++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < ticks; i++) perTick.run();
            runs[r] = System.nanoTime() - t0;
        }
        java.util.Arrays.sort(runs);
        System.out.printf("%s median=%.1f ns/tick (served %d)%n", name, runs[RUNS / 2] / (double) ticks, served);
    }

    public static void main(String[] a) {
        Object h1 = new Object(), h2 = new Object(), h3 = new Object();
        final int TICKS = 120_000, MINUTE = 120;

        cadence("S1-idle     no handlers", () -> {
            Tick.nextMinuteFn();
        }, TICKS);
        cadence("S1b-idle    rolled+drained every minute", () -> {
            Tick.minuteRolled();
            Tick.nextMinuteFn();
        }, TICKS);

        Tick.registerMinute(h1); Tick.registerMinute(h2); Tick.registerMinute(h3);
        cadence("S2-steady   3 handlers, minute every 120 ticks", new Runnable() {
            int i;
            public void run() {
                if (i++ % MINUTE == 0) Tick.minuteRolled();
                if (Tick.nextMinuteFn() != null) served++;
            }
        }, TICKS);
        cadence("S3-storm    3 handlers, minute every tick", () -> {
            Tick.minuteRolled();
            if (Tick.nextMinuteFn() != null) served++;
        }, TICKS);
        cadence("S4-churn    unregister+register every minute", new Runnable() {
            int i;
            public void run() {
                if (i++ % MINUTE == 0) { Tick.unregisterMinute(h1); Tick.registerMinute(h1); Tick.minuteRolled(); }
                if (Tick.nextMinuteFn() != null) served++;
            }
        }, TICKS);
    }
}

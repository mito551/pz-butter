package pzbutter;

import java.util.Arrays;

/**
 * Median ns per span call for {@link Spans}.
 * Run (after ./build.sh): java -cp build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar pzbutter.SpansBench
 * A: main-thread add, 9 rounds of 50,000,000 calls, a frame reset every 256 calls.
 * B: four producers x 10,000,000 addOff with one drainer, 9 rounds.
 */
public final class SpansBench {
    private SpansBench() {}

    static long addRound(int n) {
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            Spans.add(Spans.LUA, 100L, 400L);
            if ((i & 255) == 255) Spans.resetFrame();
        }
        Spans.resetFrame();
        return System.nanoTime() - t0;
    }

    static long offProducerRound(int n) throws Exception {
        final boolean[] stop = {false};
        Thread drainer = new Thread(() -> {
            while (!stop[0]) Spans.drainOff();
        });
        drainer.setDaemon(true);
        drainer.start();
        Thread[] p = new Thread[4];
        final long[] t0 = new long[1];
        for (int i = 0; i < p.length; i++) {
            p[i] = new Thread(() -> {
                while (t0[0] == 0L) Thread.onSpinWait();
                for (int j = 0; j < n; j++) Spans.addOff(Spans.LIGHTING, 100L, 400L);
            }, "p" + i);
            p[i].setDaemon(true);
        }
        for (Thread th : p) th.start();
        Thread.onSpinWait();
        long start = System.nanoTime();
        t0[0] = start;
        for (Thread th : p) th.join();
        long elapsed = System.nanoTime() - start;
        stop[0] = true;
        drainer.join();
        return elapsed;
    }

    static double median(long[] r, long calls) {
        Arrays.sort(r);
        return r[r.length / 2] / (double) calls;
    }

    public static void main(String[] a) throws Exception {
        if (!Spans.guard.on) Spans.guard.on = true;
        for (int i = 0; i < 3; i++) addRound(10_000_000);
        long[] r = new long[9];
        for (int i = 0; i < r.length; i++) r[i] = addRound(50_000_000);
        System.out.printf("Spans.add: %.3f ns/call%n", median(r, 50_000_000));

        for (int i = 0; i < 2; i++) offProducerRound(1_000_000);
        for (int i = 0; i < r.length; i++) r[i] = offProducerRound(2_000_000);
        System.out.printf("Spans.addOff: %.3f ns/call (4 producers)%n", median(r, 4L * 2_000_000));
    }
}

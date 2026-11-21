package pzbutter;

import java.util.Arrays;

/**
 * Median ns per call for the two per-frame telemetry units.
 * Run (after ./build.sh): java -cp build/test-classes:$PZ/projectzomboid.jar:$PZ/ZombieBuddy.jar pzbutter.TelemetryBench
 * Scenario A: FrameWindow.add, 9 rounds of 100,000,000 calls (after 3 warm-up rounds of 10,000,000).
 * Scenario B: AllocGc.frameEnd with MAIN, RENDER and LIGHTING all watched (three live threads), 9 rounds of 2,000,000 calls (after 3 of 200,000).
 */
public final class TelemetryBench {
    private TelemetryBench() {}

    static long addRound(int n) {
        long t0 = System.nanoTime();
        long v = 16_000_000L;
        for (int i = 0; i < n; i++) {
            FrameWindow.add(v);
            v += 3;
            if (v > 40_000_000L) v = 16_000_000L;
        }
        return System.nanoTime() - t0;
    }

    static long endRound(int n) {
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) AllocGc.frameEnd();
        return System.nanoTime() - t0;
    }

    static double median(long[] r, int n) {
        Arrays.sort(r);
        return r[r.length / 2] / (double) n;
    }

    public static void main(String[] a) throws Exception {
        FrameWindow.resetForTest();
        for (int i = 0; i < 3; i++) addRound(10_000_000);
        long[] r = new long[9];
        for (int i = 0; i < r.length; i++) r[i] = addRound(100_000_000);
        System.out.printf("FrameWindow.add: %.3f ns/call%n", median(r, 100_000_000));

        AllocGc.resetForTest();
        AllocGc.init();
        if (!AllocGc.allocAvailable) { System.out.println("AllocGc.frameEnd: allocation counters unavailable"); return; }
        Thread[] t = new Thread[2];
        boolean[] stop = {false};
        for (int i = 0; i < 2; i++) {
            t[i] = new Thread(() -> { while (!stop[0]) { try { Thread.sleep(5); } catch (InterruptedException e) { return; } } });
            t[i].setDaemon(true);
            t[i].start();
        }
        AllocGc.watch(AllocGc.MAIN, Thread.currentThread());
        AllocGc.watch(AllocGc.RENDER, t[0]);
        AllocGc.watch(AllocGc.LIGHTING, t[1]);
        for (int i = 0; i < 3; i++) endRound(200_000);
        for (int i = 0; i < r.length; i++) r[i] = endRound(2_000_000);
        System.out.printf("AllocGc.frameEnd: %.3f ns/call%n", median(r, 2_000_000));
        stop[0] = true;
    }
}

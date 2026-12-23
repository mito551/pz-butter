package pzbutter;

/** E7: percentiles by nearest rank, and a slow frame blamed on the latest event within 750 ms. Run with -ea. */
final class PerfProfileTest {
    private PerfProfileTest() {}

    static void run() {
        boolean was = PerfProfile.active;
        try {
            PerfProfile.drain();
            PerfProfile.active = true;
            long ms = 1_000_000L, t = 10_000 * ms;
            for (int i = 0; i < 196; i++) PerfProfile.frame(16 * ms, t);
            PerfProfile.note(PerfProfile.Cause.CHUNK, t);
            PerfProfile.frame(80 * ms, t + 100 * ms);
            PerfProfile.note(PerfProfile.Cause.VEHICLE, t + 2000 * ms);
            PerfProfile.frame(80 * ms, t + 2200 * ms);
            PerfProfile.note(PerfProfile.Cause.MENU, t + 4000 * ms);
            PerfProfile.frame(80 * ms, t + 4750 * ms);
            PerfProfile.frame(80 * ms, t + 4751 * ms);
            String line = PerfProfile.drain();
            assert line.equals("profile: frames=200 p50=16.0 p95=16.0 p99=80.0 stutters=4 (vehicle=1 chunk=1 menu=1 other=1)") : line;
            assert PerfProfile.drain() == null : "nothing left";
            for (int i = 1; i <= 5000; i++) PerfProfile.frame(i * ms / 1000, t);
            line = PerfProfile.drain();
            assert line.startsWith("profile: frames=4096 p50=2.95 ") : "the last 4096: " + line;
        } finally { PerfProfile.active = was; }
    }
}

package pzbutter;

/** {@link GcSlack}: when a collection is due, and what it learns from a real one. */
final class GcSlackTest {
    private static final long MB = 1 << 20;
    static byte[] keep;

    static void run() {
        assert GcSlack.missing(0, 50 * MB, MB, MB) == 0 : "nothing known yet";
        assert GcSlack.missing(100 * MB, 30 * MB, MB, MB) == 0 : "30 of 100 MB, 1 MB a step: not due";
        assert GcSlack.missing(100 * MB, 40 * MB, MB, MB) == 60 * MB : "two fifths full";
        assert GcSlack.missing(300 * MB, 150 * MB, MB, MB) == 0 : "150 MB would be too much to fill";
        assert GcSlack.missing(300 * MB, 294 * MB, MB, MB) == 6 * MB : "six steps before it is full";
        assert GcSlack.missing(100 * MB, 30 * MB, 12 * MB, MB) == 70 * MB : "much is allocated in every step";
        assert GcSlack.missing(100 * MB, 104 * MB, MB, 2 * MB) == 2 * MB : "over the estimate: one region";
        assert GcSlack.median(new long[] {9, 1, 5, 0, 0}, 3) == 5;

        if (!GcSlack.beans()) return;   // a test machine whose Java chose another collector
        GcSlack.sample();
        boolean came = false;
        for (int i = 0; i < 40_000 && !came; i++) { keep = new byte[256 << 10]; if (i % 16 == 0) came = GcSlack.sample(); }
        assert came : "10 GB of short-lived arrays bring a collection";
        assert GcSlack.PRODUCER.nextCostNs() >= 1_000_000 : "its pause is learned";
    }
}

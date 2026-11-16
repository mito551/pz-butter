package pzbutter;

/** Plan 24a: GL counters, shadow state, buffer owners. */
final class GlTest {
    private GlTest() {}

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static void run() throws Exception {
        countsAndSwap();
        swapPublishesWhole();
        countsFromTwoThreads();
        namesMatch();
    }

    static void countsAndSwap() {
        GlCounts.swap();   // flush whatever earlier tests left
        long[] c = GlCounts.C;
        c[GlCounts.DRAW_ELEMENTS] += 3;
        c[GlCounts.VERTICES] += 12;
        GlCounts.swap();
        check(GlCounts.last()[GlCounts.DRAW_ELEMENTS] == 3 && GlCounts.last()[GlCounts.VERTICES] == 12, "frame deltas");
        long total = GlCounts.total()[GlCounts.DRAW_ELEMENTS];
        GlCounts.swap();
        check(GlCounts.last()[GlCounts.DRAW_ELEMENTS] == 0 && GlCounts.last()[GlCounts.VERTICES] == 0, "second swap zeros");
        check(GlCounts.total()[GlCounts.DRAW_ELEMENTS] == total, "total keeps");
    }

    static void swapPublishesWhole() throws Exception {
        GlCounts.swap();
        boolean[] stop = {false};
        String[] bad = {null};
        Thread reader = new Thread(() -> {
            while (!stop[0]) {
                long[] a = GlCounts.last();
                if (a[GlCounts.DRAW_ARRAYS] != a[GlCounts.DRAW_ELEMENTS]) { bad[0] = a[GlCounts.DRAW_ARRAYS] + " vs " + a[GlCounts.DRAW_ELEMENTS]; return; }
            }
        });
        reader.start();
        for (int i = 0; i < 100_000; i++) {
            GlCounts.C[GlCounts.DRAW_ARRAYS]++;
            GlCounts.C[GlCounts.DRAW_ELEMENTS]++;
            GlCounts.swap();
        }
        stop[0] = true;
        reader.join();
        check(bad[0] == null, "half-copied frame " + bad[0]);
    }

    static void countsFromTwoThreads() throws Exception {
        GlCounts.swap();
        Runnable r = () -> { for (int i = 0; i < 1_000_000; i++) GlCounts.C[GlCounts.PROGRAM]++; };
        Thread a = new Thread(r), b = new Thread(r);
        a.start(); b.start(); a.join(); b.join();
        GlCounts.swap();
        long v = GlCounts.last()[GlCounts.PROGRAM];
        check(v >= 1_000_000 && v <= 2_000_000, "two threads " + v);
    }

    static void namesMatch() {
        check(GlCounts.NAMES.length == GlCounts.N, "names length");
        for (String n : GlCounts.NAMES) check(n != null, "null name");
    }
}

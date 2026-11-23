package pzbutter;

/** Phase H: render preparation off the game thread. */
final class RenderPrepTest {
    private RenderPrepTest() {}

    static void run() {
        visJoinWaits();
        visFailureStickyInline();
        visSplitScreenOff();
        visWorkerOnly();
        visRewrites();
    }

    static void visJoinWaits() {
        var h = new RenderPrep.Handoff("t-join");
        try {
            Object drawer = new Object(), other = new Object();
            int[] done = {0};
            boolean[] onWorker = {false};
            assert h.start(drawer, () -> {
                try { Thread.sleep(60); } catch (InterruptedException ignored) { }
                onWorker[0] = h.onWorker();
                done[0] = 1;
            });
            assert !h.onWorker() : "the game thread is not the worker";
            assert !h.join(other) : "another drawer: compute inline";
            assert h.join(drawer) && done[0] == 1 : "join waits for the worker";
            assert h.waits == 1 && h.joins == 1 && h.inline == 1 : h.waits + " " + h.joins + " " + h.inline;
            assert onWorker[0] : "ran on the worker";
            assert !h.join(drawer) : "taken: the second join is inline";
        } finally { h.stop(); }
    }

    static void visFailureStickyInline() {
        var h = new RenderPrep.Handoff("t-fail");
        try {
            Object d = new Object();
            assert h.start(d, () -> { throw new IllegalStateException("boom"); });
            assert !h.join(d) && h.failed() : "a failed worker joins as inline";
            assert !h.start(d, () -> { }) : "sticky: nothing starts after a failure";
            assert !h.join(d);
        } finally { h.stop(); }
    }

    static void visSplitScreenOff() {
        assert RenderPrep.visAllowed(1, true, true);
        assert !RenderPrep.visAllowed(2, true, true) : "split screen";
        assert !RenderPrep.visAllowed(1, false, true) : "vision polygon option off";
        assert !RenderPrep.visAllowed(1, true, false) : "new visibility option off";
    }

    static void visWorkerOnly() {
        var h = new RenderPrep.Handoff("t-unjoined");
        try {
            Object a = new Object(), b = new Object();
            int[] ran = {0};
            assert h.start(a, () -> ran[0]++);
            assert h.start(b, () -> ran[0]++) : "a task never joined is waited for, then replaced";
            assert ran[0] == 1 : "the first one ended before the second started";
            assert h.join(b) && ran[0] == 2;
        } finally { h.stop(); }
    }

    static void visRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] e = BakeRewrites.visEntry(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] j = BakeRewrites.visJoin(FastTest.bytes("zombie/vispoly/VisibilityPolygon2.class"), cl);
        assert j != null && ZombieMemoTest.verified(j);
        byte[] w = BakeRewrites.visWalk(FastTest.bytes("zombie/vispoly/VisibilityPolygon2$Drawer.class"), cl);
        assert w != null && ZombieMemoTest.verified(w);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.visEntry(z, cl) == null && BakeRewrites.visJoin(z, cl) == null && BakeRewrites.visWalk(z, cl) == null;
    }
}

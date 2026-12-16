package pzbutter.horde;

/** horde render: page packing and the 5-frame slot retirement, the Job race guard, the guard trip. */
public final class HordeRenderTest {
    public static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() {
        pageCaps();
        retirement();
        jobRaceGuard();
        guardTrips();
    }

    /** Every level's tile counts are positive and level 3 packs the most tiles. */
    private static void pageCaps() {
        int prev = 0;
        for (int l = 0; l < 4; l++) {
            int c = Page.cap(l);
            assert c > 0 : "level " + l + " packs " + c;
            assert c > prev : "a higher level (smaller tile) packs more tiles";
            prev = c;
        }
        Page p = new Page(3, null);
        assert p.tw == 96 && p.th == 108 : "level 3's tile is 192x0.5 x 216x0.5, got " + p.tw + "x" + p.th;
        assert p.count == p.cols * (2048 / p.th);
        assert p.slots[1].px == p.tw && p.slots[1].py == 0 : "the tile's corner follows its index";
        assert p.slots[p.cols].py == p.th : "the second row starts one tile down";
        assert p.slots.length == p.count && p.nfree == p.count;
    }

    private static void retirement() {
        Page p = new Page(3, null);
        Slot a = p.take(), b = p.take();
        assert a != null && b != null && a != b;
        p.retire(a, 100);
        assert !a.ready && a.zombie == null && a.gen == 1 : "retire unpins at once";
        p.drainRetired(104);
        assert p.count - p.nfree == 2 : "the retired slot is not back after 4 frames: a and b are both still out";
        p.drainRetired(105);
        assert p.nfree == p.count - 1 : "back after 5 frames";
        assert p.take() == a : "the retired slot returns to the pool";
        p.releaseAll();
        assert p.isFullyEmpty() : "releaseAll empties the page";
        assert p.take() != null;
    }

    /** A Job whose slot was re-owned (gen) never declares the new owner's picture ready. */
    private static void jobRaceGuard() {
        Page p = new Page(3, null);
        Slot s = p.take();
        Job j = new Job();
        j.slot = s; j.gen = s.gen; j.ar = 0.5f; j.ag = 0.5f; j.ab = 0.5f; j.s = 1f; j.l = 0.1f;
        j.done();
        assert s.ready && !s.miss : "the current owner's job completes";
        float mr = s.mr;
        Job stale = new Job();
        stale.slot = s; stale.gen = s.gen - 1;
        stale.done();
        assert s.mr == mr : "a stale gen writes nothing";
        stale.skip();
        assert !s.miss : "a stale skip writes nothing";
        s.ready = false;
        j.slot = s; j.gen = s.gen;
        j.skip();
        assert s.miss : "a current skip marks the miss";
        p.retire(s, 0);
    }

    private static void guardTrips() {
        Crowd.guard.arm();
        for (int i = 0; i < 5; i++) Crowd.guard.fail(new RuntimeException(i + " boom"));
        assert !Crowd.guard.on : "five failures switch the render module off";
    }
}

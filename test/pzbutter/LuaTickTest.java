package pzbutter;

import java.util.Set;

final class LuaTickTest {
    public static final class Ev { public final String name; Ev(String n) { name = n; } }

    static void run() {
        tickSpacesAtCap();
        tickNeverStale();
        tickCheapRunsEveryFrame();
        tickStaleByTime();
        tickCappedModsAlwaysSpaced();
        tickCostSampledOneInFour();
        tickPinnedRunsEveryFrame();
        tickOffIsStock();
        tickResetsOnLuaReset();
        tickEventSlots();
        tickNestedCallNotAHandler();
        tickAlreadySkippedNotMeasured();
        tickMissedCounts();
        tickCompensatesGameTime();
        staggerFlattensLoad();
        staggerOffIdealFrame();
        staggerWithinWindow();
        rebalanceNotSooner();
        rebalanceLpt();
        costAwareWeights();
        costAwareOffCountsOne();
        slackGate();
        slackCheapestFirst();
        LuaTick.configure(0, Set.of(), 8, 0);   // leave it off for the later tests
    }

    static void slackGate() {
        var g = new LuaTick.Gate();
        long[] room = { 1_000_000 };
        g.room = () -> room[0];
        assert g.admit(1, 400_000) && g.admit(1, 400_000) : "two fit";
        assert !g.admit(1, 400_000) : "the third does not";
        assert g.admit(1, 100_000) : "a cheaper one still fits";
        room[0] = 100_000;
        assert !g.admit(2, 200_000) && g.admit(2, 100_000) : "a new frame re-reads the room";
        // wired in: a handler whose cost does not fit waits, and runs again when the room is back
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(60);
        boolean was = LuaTick.slackOn;
        var oldRoom = LuaTick.gate.room;
        try {
            LuaTick.slackOn = true;
            LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);
            LuaTick.gate.room = () -> 500_000;
            assert !LuaTick.due(0, 0, 1) : "1 ms handler, 0.5 ms room: waits";
            LuaTick.gate.room = () -> 5_000_000;
            assert LuaTick.due(0, 0, 2) : "room is back: runs";
        } finally { LuaTick.slackOn = was; LuaTick.gate.room = oldRoom; }
    }

    /** One fire of the event with three handlers; true = that handler was skipped. */
    private static boolean[] fire(Ev ev, Object[] fns) {
        boolean[] skipped = new boolean[fns.length];
        LuaTick.eventEnter(ev);
        for (int h = 0; h < fns.length; h++) { skipped[h] = LuaTick.callEnter(fns[h], false); LuaTick.callExit(); }
        LuaTick.eventExit();
        return skipped;
    }

    static void slackCheapestFirst() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(60);
        boolean was = LuaTick.slackOn;
        var oldRoom = LuaTick.gate.room;
        try {
            LuaTick.slackOn = true;
            LuaTick.frameEnd(0);                        // the clock starts at 0, whatever earlier tests left in it
            var ev = new Ev("OnTick");
            Object[] fns = { new Object(), new Object(), new Object() };
            LuaTick.gate.room = () -> Long.MAX_VALUE;
            long[] cost = { 3_000_000, 1_000_000, 1_000_000 };
            for (int h = 0; h < 3; h++) { LuaTick.due(0, h, 0); LuaTick.ran(0, h, cost[h]); }
            fire(ev, fns);                              // the slot learns it has three handlers
            LuaTick.frameEnd(0);
            LuaTick.gate.room = () -> 3_500_000;
            boolean[] s = fire(ev, fns);
            assert s[0] && !s[1] && !s[2] : "the two cheap ones take the room, not the first in call order: " + java.util.Arrays.toString(s);
            LuaTick.gate.room = () -> 0;
            LuaTick.frameEnd(300_000_000L);             // past the staleness bound
            s = fire(ev, fns);
            assert !s[0] : "a stale handler is never starved";
        } finally { LuaTick.slackOn = was; LuaTick.gate.room = oldRoom; }
    }

    static void tickSpacesAtCap() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);   // measured expensive
        int n = 0;
        for (long f = 1; f <= 240; f++) if (LuaTick.due(0, 0, f)) { n++; LuaTick.ran(0, 0, 1_000_000); }
        assert n == 60 : "every 4th frame at 240 fps / 60 Hz: " + n;
    }

    static void tickNeverStale() {
        LuaTick.configure(1, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);   // n would be 240; the cap is 8
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);
        long last = 0, worst = 0;
        for (long f = 1; f <= 200; f++) if (LuaTick.due(0, 0, f)) { worst = Math.max(worst, f - last); last = f; }
        assert worst <= 8 : "gap " + worst;
    }

    static void tickCheapRunsEveryFrame() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 5_000);   // 5 us < 20 us
        int n = 0;
        for (long f = 1; f <= 100; f++) if (LuaTick.due(0, 0, f)) { n++; LuaTick.ran(0, 0, 5_000); }
        assert n == 100 : "cheap every frame: " + n;
        for (long f = 0; f < 5; f++) assert LuaTick.due(0, 1, f) : "unmeasured handler runs every frame";
    }

    static void tickPinnedRunsEveryFrame() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.pin(0, 0, "reads input");
        LuaTick.ran(0, 0, 5_000_000);
        int n = 0;
        for (long f = 1; f <= 50; f++) if (LuaTick.due(0, 0, f)) n++;
        assert n == 50 : "pinned every frame: " + n;
    }

    static void tickOffIsStock() {
        LuaTick.configure(0, Set.of("OnTick"), 8, 20_000);
        assert !LuaTick.guard.on : "off";
        for (long f = 0; f < 20; f++) assert LuaTick.due(0, 0, f) : "hz 0 always due";
    }

    static void tickResetsOnLuaReset() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.pin(0, 0, "x");
        LuaTick.frameEnd(1_000_000_000L);
        LuaTick.reset();
        assert LuaTick.frame() == 0 : "frame back to 0";
        LuaTick.setFpsForTest(240);
        LuaTick.due(0, 0, 0); LuaTick.ran(0, 0, 1_000_000);
        int n = 0;
        for (long f = 1; f <= 8; f++) if (LuaTick.due(0, 0, f)) n++;
        assert n == 2 : "pin forgotten, spaced again: " + n;
    }

    static void tickEventSlots() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        Ev tick = new Ev("OnTick"), other = new Ev("OnKeyPressed");
        Object fn = new Object();
        LuaTick.eventEnter(other);
        assert !LuaTick.callEnter(fn, false) : "unlisted event runs";
        LuaTick.callExit(); LuaTick.eventExit();
        LuaTick.eventEnter(tick);
        assert !LuaTick.callEnter(fn, false) : "first call runs (unmeasured)";
        LuaTick.callExit(); LuaTick.eventExit();
    }

    static void tickNestedCallNotAHandler() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        Ev tick = new Ev("OnTick");
        LuaTick.eventEnter(tick);
        assert !LuaTick.callEnter(new Object(), false);   // a handler (depth 0)
        assert !LuaTick.callEnter(new Object(), false);   // a nested Java-to-Lua call from it: untracked, never skipped
        LuaTick.callExit(); LuaTick.callExit(); LuaTick.eventExit();
        // handler ids are positions: no map keeps a one-shot closure alive
        for (int f = 0; f < 3; f++) { LuaTick.eventEnter(tick); LuaTick.callEnter(new Object(), false); LuaTick.callExit(); LuaTick.eventExit(); }
    }

    static void tickStaleByTime() {
        LuaTick.configure(1, Set.of("OnTick"), 600, 20_000);   // 1 Hz: the spacing alone would wait a second
        LuaTick.setFpsForTest(20);
        LuaTick.frameEnd(1_000_000_000L);
        LuaTick.due(0, 0, 1); LuaTick.ran(0, 0, 1_000_000);
        long last = 1_000_000_000L, worst = 0;
        for (long f = 2; f < 80; f++) {
            long now = 1_000_000_000L + (f - 1) * 50_000_000L;   // 20 fps
            LuaTick.frameEnd(now);
            LuaTick.setFpsForTest(20);
            if (LuaTick.due(0, 0, f)) { worst = Math.max(worst, now - last); last = now; LuaTick.ran(0, 0, 1_000_000); }
        }
        assert worst > 0 && worst <= 250_000_000L : "no handler waits past 250 ms: " + worst;
    }

    static void tickCappedModsAlwaysSpaced() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        assert LuaTick.every(LuaTick.CAPPED | LuaTick.MEASURED, 100) == false : "a capped mod's cheap handler is spaced";
        assert LuaTick.every(LuaTick.CAPPED | LuaTick.MEASURED | LuaTick.PINNED, 1_000_000) == false : "and a scanned one";
        assert LuaTick.every(LuaTick.CAPPED | LuaTick.MEASURED | LuaTick.FORCED, 1_000_000) : "one pinned after an error is not";
        assert LuaTick.every(LuaTick.CAPPED, 100) : "nor an unmeasured one";
        assert LuaTick.every(LuaTick.MEASURED, 100) && !LuaTick.every(LuaTick.MEASURED, 1_000_000);
    }

    static void tickCostSampledOneInFour() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        assert LuaTick.sample(0, 0) : "the first run is always measured";
        LuaTick.ran(0, 0, 1_000_000);
        int n = 0;
        for (int i = 0; i < 400; i++) if (LuaTick.sample(0, 0)) n++;
        assert n == 100 : n;
        LuaTick.ran(0, 1, 1_000_000);
        int a = 0, b = 0;   // two handlers taking turns: neither may take all the samples
        for (int i = 0; i < 400; i++) { if (LuaTick.sample(0, 0)) a++; if (LuaTick.sample(0, 1)) b++; }
        assert a == 100 && b == 100 : a + " " + b;
    }

    static void tickAlreadySkippedNotMeasured() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        Ev tick = new Ev("OnTick");
        LuaTick.setFpsForTest(240);
        for (int f = 0; f < 5; f++) { LuaTick.eventEnter(tick); assert !LuaTick.callEnter(new Object(), true); LuaTick.callExit(); LuaTick.eventExit(); LuaTick.frameEnd(1000L * f + 1_000_000_000L); }
        LuaTick.eventEnter(tick);
        assert !LuaTick.callEnter(new Object(), false) : "never measured as cheap: still unmeasured, runs";
        LuaTick.callExit(); LuaTick.eventExit();
    }

    static void tickMissedCounts() {
        assert LuaTick.missed(0, 7) == 1 : "first run";
        assert LuaTick.missed(6, 7) == 1 : "ran last time";
        assert LuaTick.missed(3, 7) == 4 : "stands for the 3 skipped fires and this one";
        assert LuaTick.missed(7, 7) == 1 && LuaTick.missed(9, 7) == 1 : "counter went back (reset): no scaling";
    }

    /** A spaced handler sees GameTime.perObjectMultiplier scaled by the fires it stands for while it runs, and stock's value after. */
    static void tickCompensatesGameTime() {
        zombie.GameTime saved = zombie.GameTime.instance;
        try {
            zombie.GameTime gt = new zombie.GameTime();
            zombie.GameTime.instance = gt;
            gt.perObjectMultiplier = 1f;
            LuaTick.reset();
            LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
            LuaTick.setFpsForTest(240);
            Ev tick = new Ev("OnTick");
            Object fn = new Object();
            float sum = 0;
            int ran = 0;
            for (int f = 0; f < 240; f++) {
                LuaTick.eventEnter(tick);
                boolean skip = LuaTick.callEnter(fn, false);
                if (!skip) {
                    ran++;
                    sum += gt.perObjectMultiplier;   // what the handler's getMultiplier() is scaled by
                    long t0 = System.nanoTime(); while (System.nanoTime() - t0 < 100_000) { }   // costs 100 us: spaced
                }
                LuaTick.callExit();
                assert gt.perObjectMultiplier == 1f : "restored after the call";
                LuaTick.eventExit();
                LuaTick.frameEnd(1_000_000_000L + (f + 1) * 4_166_667L);
                LuaTick.setFpsForTest(240);
            }
            assert ran < 120 : "spaced: " + ran;
            assert Math.abs(sum - 240) <= 4 : "the handler's calls add up to stock's 240 fires of game time: " + sum;
        } finally {
            zombie.GameTime.instance = saved;
            LuaTick.reset();
            LuaTick.configure(0, Set.of(), 8, 0);
        }
    }

    // ---- C6 luaTickStagger, C7 luaTickCostAware ----

    private static final long FRAME_NS = 16_666_667L;

    /** Runs the dispatcher for the frames, handler h costing cost[h] ns; the due handlers of each frame are returned. */
    private static java.util.List<int[]> simulate(int handlers, long[] cost, int frames) {
        java.util.List<int[]> perFrame = new java.util.ArrayList<>();
        for (int i = 0; i < frames; i++) {
            long f = LuaTick.frame();
            var ran = new java.util.ArrayList<Integer>();
            for (int h = 0; h < handlers; h++) if (LuaTick.due(0, h, f)) { LuaTick.ran(0, h, cost[h]); ran.add(h); }
            perFrame.add(ran.stream().mapToInt(Integer::intValue).toArray());
            LuaTick.frameEnd((i + 1) * FRAME_NS);
        }
        return perFrame;
    }

    private static long[] costs(int n, long c) { long[] a = new long[n]; java.util.Arrays.fill(a, c); return a; }

    private static void staggered(boolean on, boolean costAware) {
        LuaTick.configure(15, Set.of("OnTick"), 8, 20_000);   // 60 fps / 15 Hz: every 4th frame
        LuaTick.setStagger(on, costAware);
    }

    static void staggerFlattensLoad() {
        staggered(false, false);
        var plain = simulate(12, costs(12, 100_000), 400);
        int plainMax = plain.stream().skip(40).mapToInt(a -> a.length).max().getAsInt();
        assert plainMax == 12 : "without stagger all twelve land on the same frame: " + plainMax;
        staggered(true, false);
        var spread = simulate(12, costs(12, 100_000), 400);
        int max = spread.stream().skip(40).mapToInt(a -> a.length).max().getAsInt();
        assert max <= 4 : "twelve handlers every 4th frame: at most ceil(12/4)+1 per frame, got " + max;
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    static void staggerOffIdealFrame() {
        staggered(true, false);
        var frames = simulate(12, costs(12, 100_000), 200);
        var last = new long[12];
        boolean off = false;
        for (int f = 0; f < frames.size(); f++) for (int h : frames.get(f)) { if (last[h] > 0 && f - last[h] != 4) off = true; last[h] = f; }
        assert off : "a crowded ideal frame sends a handler to a neighbour";
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    static void staggerWithinWindow() {
        staggered(true, false);
        var frames = simulate(12, costs(12, 100_000), 600);
        var last = new long[12];
        java.util.Arrays.fill(last, -1);
        for (int f = 0; f < frames.size(); f++) for (int h : frames.get(f)) {
            if (last[h] >= 0 && f > 20) { long gap = f - last[h]; assert gap >= 2 && gap <= 6 && gap <= 8 : "gap " + gap + " is outside 4 +- 2 and the stale cap"; }
            last[h] = f;
        }
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    /** n = 6: no handler ever waits less than n - n/2 frames, also across the re-placing at frame 240. */
    static void rebalanceNotSooner() {
        LuaTick.configure(10, Set.of("OnTick"), 8, 20_000);   // 60 fps / 10 Hz
        LuaTick.setStagger(true, false);
        var frames = simulate(12, costs(12, 100_000), 600);
        var last = new long[12];
        java.util.Arrays.fill(last, -1);
        for (int f = 0; f < frames.size(); f++) for (int h : frames.get(f)) {
            if (last[h] >= 0 && f > 20) assert f - last[h] >= 3 && f - last[h] <= 8 : "gap " + (f - last[h]) + " at frame " + f;
            last[h] = f;
        }
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    /** Four heavy and eight light handlers every 4th frame: after the re-placing no frame carries two heavy ones. */
    static void rebalanceLpt() {
        staggered(true, true);
        long[] cost = new long[12];
        for (int h = 0; h < 12; h++) cost[h] = h < 4 ? 1_000_000 : 100_000;
        simulate(12, cost, 250);   // the 240th frame rebalanced
        long f = LuaTick.frame();
        int[] heavyPerFrame = new int[8];
        for (int h = 0; h < 4; h++) { long d = LuaTick.dueFrameOf(0, h); assert d >= f : "due " + d + " from " + f; if (d - f < 8) heavyPerFrame[(int) (d - f)]++; }
        for (int c : heavyPerFrame) assert c <= 1 : "heavy handlers share a frame: " + java.util.Arrays.toString(heavyPerFrame);
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    static void costAwareWeights() {
        staggered(true, true);
        // one heavy handler (1 ms) and four light ones (50 us): a light handler is placed away from the heavy one's frame
        long[] cost = {1_000_000, 50_000, 50_000, 50_000, 50_000};
        var frames = simulate(5, cost, 120);
        int shared = 0, total = 0;
        for (int f = 40; f < frames.size(); f++) { var a = frames.get(f); if (java.util.Arrays.stream(a).anyMatch(h -> h == 0)) { total++; if (a.length > 1) shared++; } }
        assert total > 0 && shared * 3 <= total : "the heavy handler mostly runs alone: " + shared + " of " + total;
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    static void costAwareOffCountsOne() {
        staggered(true, false);
        long[] cost = {1_000_000, 50_000, 50_000, 50_000, 50_000};
        var frames = simulate(5, cost, 120);
        int max = frames.stream().skip(40).mapToInt(a -> a.length).max().getAsInt();
        assert max <= 2 : "five handlers every 4th frame, equal weights: at most 2 per frame, got " + max;
        LuaTick.configure(0, Set.of(), 8, 0);
    }
}

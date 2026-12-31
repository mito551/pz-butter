package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Unit tests for G3 (urgent SquareDefer, split-screen points, vanilla exemption), G4 (per-handler isolation, blame), and G6 (driveSkipMods, driveStrength). */
final class SquareDeferUrgentTest {
    private SquareDeferUrgentTest() {}

    static void run() {
        urgentGets3xBudgetAndFloorWhenZero();
        nonUrgentStopsAtNormalBudget();
        twoPlayerPointsPickNearestAndUrgent();
        vanillaAndSkipModsBypass();
        perHandlerIsolationAndBlameHygiene();
        driveStrengthPresetAndPrecedence();
        System.out.println("ok squareDeferUrgent");
    }

    private static final class TestWorld extends SquareDefer.World {
        final List<Object> dispatched = new ArrayList<>();
        final Map<Long, Object> chunks = new HashMap<>();
        final double[] xs = new double[4], ys = new double[4];
        final boolean[] veh = new boolean[4];
        int np = 1;
        long stepPerDispatchNs = 500_000L;
        long nowNs = 1_000_000L;

        Object chunk(int wx, int wy) { return chunks.computeIfAbsent(SquareQueue.key(wx, wy), k -> new int[] { wx, wy }); }
        Object sq(int wx, int wy, int idx) { return new Object[] { wx * 8 + (idx & 7), wy * 8 + ((idx >>> 3) & 7), chunk(wx, wy) }; }

        @Override boolean ownerThread() { return true; }
        @Override Object chunkOf(Object sq) { return ((Object[]) sq)[2]; }
        @Override int sx(Object sq) { return (Integer) ((Object[]) sq)[0]; }
        @Override int sy(Object sq) { return (Integer) ((Object[]) sq)[1]; }
        @Override boolean hasGenerator(Object sq) { return false; }
        @Override int cwx(Object chunk) { return ((int[]) chunk)[0]; }
        @Override int cwy(Object chunk) { return ((int[]) chunk)[1]; }
        @Override Object loadedChunk(int wx, int wy) { return chunks.get(SquareQueue.key(wx, wy)); }
        @Override boolean newChunk(Object chunk) { return false; }
        @Override boolean hasPlayer() { return np > 0; }
        @Override double px() { return xs[0]; }
        @Override double py() { return ys[0]; }
        @Override boolean inVehicle() { return veh[0]; }
        @Override int playerPoints(double[] ox, double[] oy, boolean[] ov) {
            for (int i = 0; i < np; i++) { ox[i] = xs[i]; oy[i] = ys[i]; ov[i] = veh[i]; }
            return np;
        }
        @Override int gameFpsCap() { return 60; }
        @Override boolean paused() { return false; }
        @Override void dispatch(String event, Object item) {
            dispatched.add(item);
            nowNs += stepPerDispatchNs;
        }
    }

    static void urgentGets3xBudgetAndFloorWhenZero() {
        SquareDefer.mainMenu();
        TestWorld w = new TestWorld();
        w.xs[0] = 100; w.ys[0] = 100;
        SquareDefer.world = w;
        SquareDefer.clock = () -> w.nowNs;
        SquareDefer.guard.on = true;
        SquareDefer.deferring = true;
        SquareDefer.urgentTiles = 16;
        try {
            Object urgentChunk = w.chunk(12, 12);
            // Queue 16 squares in urgent chunk (12,12 -> centre 100,100) and 16 in far chunk (40,40 -> centre 324,324)
            for (int i = 0; i < 16; i++) SquareDefer.onEvent("LoadGridsquare", w.sq(12, 12, i));
            for (int i = 0; i < 16; i++) SquareDefer.onEvent("LoadGridsquare", w.sq(40, 40, i));
            // 1 ms budget -> urgent gets max(3*1 ms, 4 ms) = 4 ms -> 8 items (0.5 ms each) minimum, and stops before far chunk
            int ran = SquareDefer.drain(1_000_000L);
            check(ran >= 8, "urgent chunk got amplified budget, ran=" + ran);
            for (Object o : w.dispatched) check(((Object[]) o)[2] == urgentChunk, "only urgent chunk ran after normal budget expired");

            // Floor when budget is 0 and urgent remains -> runs 1 urgent chunk (all remaining items of that chunk)
            w.dispatched.clear();
            int floorRan = SquareDefer.drain(0L);
            check(floorRan > 0 && SquareDefer.q.get(SquareQueue.key(12, 12)) == null, "zero-budget urgent floor drained urgent chunk");
            check(SquareDefer.q.get(SquareQueue.key(40, 40)) != null, "far chunk left queued on zero-budget floor");
        } finally {
            SquareDefer.urgentTiles = 0;
            SquareDefer.mainMenu();
            SquareDefer.world = null;
            SquareDefer.clock = System::nanoTime;
        }
    }

    static void nonUrgentStopsAtNormalBudget() {
        SquareDefer.mainMenu();
        TestWorld w = new TestWorld();
        w.xs[0] = 100; w.ys[0] = 100;
        w.stepPerDispatchNs = 500_000L;   // 0.5 ms/item -> 8 items = 4 ms > 1 ms budget
        SquareDefer.world = w;
        SquareDefer.clock = () -> w.nowNs;
        SquareDefer.guard.on = true;
        SquareDefer.deferring = true;
        SquareDefer.urgentTiles = 16;
        try {
            for (int i = 0; i < 24; i++) SquareDefer.onEvent("LoadGridsquare", w.sq(40, 40, i));
            int ran = SquareDefer.drain(1_000_000L);
            check(ran == SquareDefer.CLOCK_EVERY, "non-urgent stops at normal budget check, ran=" + ran);
        } finally {
            SquareDefer.urgentTiles = 0;
            SquareDefer.mainMenu();
            SquareDefer.world = null;
            SquareDefer.clock = System::nanoTime;
        }
    }

    static void twoPlayerPointsPickNearestAndUrgent() {
        SquareQueue q = new SquareQueue();
        q.pushTo(q.bucketAt(12, 12), "p1");   // (100, 100)
        q.pushTo(q.bucketAt(62, 62), "p2");   // (500, 500)
        q.pushTo(q.bucketAt(35, 35), "mid");  // (284, 284)
        double[] xs = { 100, 500 }, ys = { 100, 500 };
        long[] out = new long[3];
        int n = q.pickNMulti(xs, ys, 2, 0, 0, 0, 0, out, 3);
        check(n == 3 && out[2] == SquareQueue.key(35, 35), "midpoint picked last between two players");
        check(SquareQueue.isUrgent(q.get(SquareQueue.key(62, 62)), xs, ys, 2, 16), "P2 chunk urgent");
        check(!SquareQueue.isUrgent(q.get(SquareQueue.key(35, 35)), xs, ys, 2, 16), "midpoint not urgent");
    }

    static void vanillaAndSkipModsBypass() {
        String[] skip = LuaHeavyTicks.parseSkipMods("tempo_perfkit, MyMod");
        check(!SquareDefer.shouldDeferClosure("media/lua/server/Map/MapObjects.lua", skip), "vanilla runs inline");
        check(!SquareDefer.shouldDeferClosure("/mods/tempo_perfkit/42/media/lua/client/a.lua", skip), "skipMod runs inline");
        check(!SquareDefer.shouldDeferClosure("/mods/MyMod/42/media/lua/shared/b.lua", skip), "case-insensitive skipMod runs inline");
        check(SquareDefer.shouldDeferClosure("/mods/OtherMod/42/media/lua/shared/c.lua", skip), "ordinary mod defers");
        check(SquareDefer.shouldDeferClosure(null, skip), "unknown path defers");
    }

    static void perHandlerIsolationAndBlameHygiene() {
        SquareDefer.clearIsolation();
        SquareDefer.ownFault = false;
        SquareDefer.guard.on = true;
        SquareDefer.guard.rearm();
        try {
            Object good1 = new Object(), bad = new Object(), good2 = new Object();
            List<Object> cbs = new ArrayList<>(List.of(good1, bad, good2));
            List<Object> ran = new ArrayList<>();
            List<Throwable> logged = new ArrayList<>();
            SquareDefer.dispatchCallbacks(cbs, cb -> {
                if (cb == bad) throw new RuntimeException("broken mod");
                ran.add(cb);
            }, logged::add);
            check(SquareDefer.carefulMode, "switched to carefulMode after first throw");
            check(SquareDefer.isolatedHandlers.containsKey(bad), "failing closure isolated");
            check(ran.size() == 2 && ran.contains(good1) && ran.contains(good2), "sibling handlers still ran");
            check(logged.size() == 1, "error still logged");
            check(SquareDefer.guard.on, "user-mod error did not trip guard");

            Map<String, Boolean> bugged = new HashMap<>();
            bugged.put("Butter Smooth Frames", true);
            bugged.put("OtherBrokenMod", true);
            check(SquareDefer.clearBlame(bugged), "cleared PZButter blame when no own fault");
            check(!bugged.containsKey("Butter Smooth Frames") && bugged.containsKey("OtherBrokenMod"), "only PZButter cleared");

            SquareDefer.ownFault = true;
            bugged.put("Butter Smooth Frames", true);
            check(!SquareDefer.clearBlame(bugged) && bugged.containsKey("Butter Smooth Frames"), "keeps blame when own fault occurred");
        } finally {
            SquareDefer.clearIsolation();
            SquareDefer.ownFault = false;
        }
    }

    static void driveStrengthPresetAndPrecedence() {
        // Strength 1 / 2 / 3 with defaults
        check(SquareDefer.presetSquareBudgetMs(1, 4) == 2 && SquareDefer.presetSquareBudgetMs(2, 4) == 4 && SquareDefer.presetSquareBudgetMs(3, 4) == 6, "squareDeferMaxBudgetMs preset");
        check(SquareDefer.presetHandoffBudgetUs(1, 3000) == 2000 && SquareDefer.presetHandoffBudgetUs(2, 3000) == 3000 && SquareDefer.presetHandoffBudgetUs(3, 3000) == 5000, "chunkHandoffFrameBudgetUs preset");
        check(SquareDefer.presetHandoffBudgetUs(1, 0) == 0, "explicit off (0) stays off");
        check(SquareDefer.presetHeavyTicksMs(1, 15) == 18 && SquareDefer.presetHeavyTicksMs(2, 15) == 15 && SquareDefer.presetHeavyTicksMs(3, 15) == 12, "luaHeavyTicksMs preset");
        // Explicit user values win over driveStrength
        check(SquareDefer.presetSquareBudgetMs(1, 9) == 9, "explicit squareDeferMaxBudgetMs wins");
        check(SquareDefer.presetHandoffBudgetUs(3, 2500) == 2500, "explicit chunkHandoffFrameBudgetUs wins");
        check(SquareDefer.presetHeavyTicksMs(1, 20) == 20, "explicit luaHeavyTicksMs wins");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

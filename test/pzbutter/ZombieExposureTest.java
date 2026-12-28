package pzbutter;

/** zombieSight: the ray, the neighbour gate and the range gate. */
final class ZombieExposureTest {
    static void run() {
        ZombieExposure.Grid open = grid((x, y, nx, ny) -> false, (x, y) -> false);
        check(ZombieExposure.clear(0.5, 0.5, 5.5, 3.5, open), "open ground");
        check(ZombieExposure.clear(5.5, 3.5, 0.5, 0.5, open), "open ground, backwards");
        check(ZombieExposure.clear(0.2, 0.2, 0.8, 0.8, open), "same tile");
        // a wall on the whole x=2|3 edge
        ZombieExposure.Grid walled = grid((x, y, nx, ny) -> Math.min(x, nx) == 2 && x != nx, (x, y) -> false);
        check(!ZombieExposure.clear(0.5, 0.5, 5.5, 0.5, walled), "wall east");
        check(!ZombieExposure.clear(5.5, 0.5, 0.5, 0.5, walled), "wall west");
        check(ZombieExposure.clear(0.5, 0.5, 2.9, 0.5, walled), "stops before the wall");
        ZombieExposure.Grid pillar = grid((x, y, nx, ny) -> false, (x, y) -> x == 2 && y == 0);
        check(!ZombieExposure.clear(0.5, 0.5, 4.5, 0.5, pillar), "solid between");
        check(ZombieExposure.clear(0.5, 0.5, 2.5, 0.5, pillar), "solid target tile does not block");
        check(ZombieExposure.clear(0.5, 0.9, 4.5, 1.9, pillar), "line passes beside the pillar");
        // looking east; on foot by day the game's cone is -0.2 (78 degrees to each side), in a car 0.8 (143)
        check(ZombieExposure.inCone(1, 0, 5, 0, -0.2), "ahead");
        check(ZombieExposure.inCone(1, 0, 1, 4, -0.2), "76 degrees to the side, on foot");
        check(!ZombieExposure.inCone(1, 0, 0, 5, -0.2), "90 degrees to the side, on foot");
        check(!ZombieExposure.inCone(1, 0, -5, 0, -0.2), "behind, on foot");
        check(ZombieExposure.inCone(1, 0, -3, 4, 0.8), "127 degrees back, in a car");
        check(!ZombieExposure.inCone(1, 0, -5, 0, 0.8), "straight behind the car");
        check(ZombieExposure.inCone(1, 0, -5, 0, 1), "a full circle has no blind side");
        check(ZombieExposure.nearSeen(5, 5, (x, y) -> x == 6 && y == 6), "diagonal neighbour");
        check(!ZombieExposure.nearSeen(5, 5, (x, y) -> x == 5 && y == 5), "centre does not count");
        check(!ZombieExposure.nearSeen(5, 5, (x, y) -> x == 7), "two away");
        // nearSeenToward checks the player-side neighbour first (1 lookup on the common exposed case)
        int[] calls = {0};
        check(ZombieExposure.nearSeenToward(5, 5, 10, 5, (x, y) -> { calls[0]++; return x == 6 && y == 5; }), "player-side neighbour hit");
        check(calls[0] == 1, "player-side short-circuit takes 1 lookup, got " + calls[0]);
        calls[0] = 0;
        check(ZombieExposure.nearSeenToward(5, 5, 10, 10, (x, y) -> { calls[0]++; return x == 4 && y == 4; }), "opposite diagonal still checked");
        check(calls[0] == 2, "player-side checked first, then (-1,-1) on fallback, got " + calls[0]);
        calls[0] = 0;
        check(!ZombieExposure.nearSeenToward(5, 5, 10, 5, (x, y) -> { calls[0]++; return x == 5 && y == 5; }), "centre never counts in nearSeenToward");
        check(calls[0] == 8, "all 8 distinct neighbours checked without repeating player-side, got " + calls[0]);
        check(ZombieExposure.gate(false, 0, 100, 20), "in range");
        check(!ZombieExposure.gate(true, 0, 100, 20), "server");
        check(!ZombieExposure.gate(false, 1, 100, 20), "other level");
        check(!ZombieExposure.gate(false, 0, 401, 20), "past view distance");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, true, 1), new int[] {10, 9}), "top step, north");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, true, 3), new int[] {10, 7}), "bottom step, north");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, false, 2), new int[] {8, 10}), "middle step, west");
        // devVisCount (C-237): a repeat is the same (tile, level, player) twice in one frame; a new frame starts over
        long saved = FrameClock.frameStartNs;
        ZombieExposure.visLookups = ZombieExposure.visRepeats = 0;
        FrameClock.frameStartNs = 5;
        ZombieExposure.tally(3, 4, 0, 0);
        ZombieExposure.tally(3, 4, 0, 0);
        ZombieExposure.tally(3, 5, 0, 0);
        check(ZombieExposure.visLookups == 3 && ZombieExposure.visRepeats == 1, "same tile twice in a frame is one repeat");
        FrameClock.frameStartNs = 6;
        ZombieExposure.tally(3, 4, 0, 0);
        ZombieExposure.tally(3, 4, 1, 0);
        check(ZombieExposure.visRepeats == 1, "a new frame and another level are no repeats");
        FrameClock.frameStartNs = saved;
        ZombieExposure.visLookups = ZombieExposure.visRepeats = 0;
        // devVisCache: distinct tile/level/player keys differ, and every slot is inside the table
        check(ZombieExposure.key(3, 4, 0, 0) != ZombieExposure.key(4, 3, 0, 0) && ZombieExposure.key(3, 4, 0, 0) != ZombieExposure.key(3, 4, 1, 0)
            && ZombieExposure.key(3, 4, 0, 0) != ZombieExposure.key(3, 4, 0, 1), "cache keys tell tile, level and player apart");
        for (int i = 0; i < 1000; i++) { int sl = ZombieExposure.slot(ZombieExposure.key(i * 7, i * 13, i & 3, i & 3)); check(sl >= 0 && sl < 4096, "slot in range"); }
    }

    private interface Wall { boolean at(int x, int y, int nx, int ny); }

    private interface Solid { boolean at(int x, int y); }

    private static ZombieExposure.Grid grid(Wall w, Solid s) {
        return new ZombieExposure.Grid() {
            @Override public boolean wall(int x, int y, int nx, int ny) { return w.at(x, y, nx, ny); }
            @Override public boolean solid(int x, int y) { return s.at(x, y); }
        };
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("ZombieExposureTest: " + what); }
}

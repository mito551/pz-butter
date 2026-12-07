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
        check(ZombieExposure.nearSeen(5, 5, (x, y) -> x == 6 && y == 6), "diagonal neighbour");
        check(!ZombieExposure.nearSeen(5, 5, (x, y) -> x == 5 && y == 5), "centre does not count");
        check(!ZombieExposure.nearSeen(5, 5, (x, y) -> x == 7), "two away");
        check(ZombieExposure.gate(false, 0, 100, 20), "in range");
        check(!ZombieExposure.gate(true, 0, 100, 20), "server");
        check(!ZombieExposure.gate(false, 1, 100, 20), "other level");
        check(!ZombieExposure.gate(false, 0, 401, 20), "past view distance");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, true, 1), new int[] {10, 9}), "top step, north");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, true, 3), new int[] {10, 7}), "bottom step, north");
        check(java.util.Arrays.equals(ZombieExposure.landing(10, 10, false, 2), new int[] {8, 10}), "middle step, west");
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

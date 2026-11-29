package pzbutter;

/** gridStackInterval over three scans: one decision, per player, and nothing skipped once the gate is off. */
final class GridGateScansTest {
    static void run() {
        GridGate.resetForTest();
        check(!GridGate.skipped(0) && !GridGate.skipped(3) && !GridGate.skipped(-1) && !GridGate.skipped(9), "nothing decided: run");
        boolean was = WorldPatches.gridGuard.on;
        try {
            WorldPatches.gridGuard.on = false;
            check(!WorldPatches.onPointsEnter() && WorldPatches.onGridEnter() == null, "off: all three run");
        } finally { WorldPatches.gridGuard.on = was; }
        // the forced input of the decision is the old dirty flag's path: it runs whatever the interval says
        check(GridGate.shouldRun(1, 10, 1, 1, 0, 2, false, 30) && !GridGate.shouldRun(1, 11, 1, 1, 0, 2, false, 30)
            && GridGate.shouldRun(1, 12, 1, 1, 0, 2, true, 30), "standing still skips; forced runs");
        check(GridGate.shouldRun(2, 11, 1, 1, 0, 2, false, 30), "each player has its own state");
        GridGate.resetForTest();
        for (String m : new String[] {"CalculatePointsOfInterest", "CalculateBuildingsToCollapse", "checkHiddenBuildingLevels"})
            check(java.util.Arrays.stream(zombie.iso.fboRenderChunk.FBORenderCutaways.class.getDeclaredMethods()).anyMatch(x -> x.getName().equals(m)), "the game has " + m);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("GridGateScansTest: " + what); }
}

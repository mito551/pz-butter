package pzbutter;

import java.util.function.BiPredicate;

/** Tests for Task 2.1 ({@link VehicleChunkGuard}). Run from SelfTest. */
final class VehicleChunkGuardTest {
    private VehicleChunkGuardTest() {}

    static void run() {
        stationaryRequiresAllNine();
        movingEastToleratesTrailingEdge();
        movingDiagonalProtectsForwardAndLateral();
        missingCenterAlwaysFreezes();
        missingForwardAlwaysFreezes();
        remoteVehicleKeepsFullGrid();
        hoistSkipsSameFrameSameChunk();
        hoistRechecksOnChunkCrossOrNextFrame();
        bytecodeRewritesVerifyAndCompose();
        VehicleChunkGuard.resetForTest();
    }

    private static final BiPredicate<Integer, Integer> ALL_VALID = (x, y) -> true;

    private static void stationaryRequiresAllNine() {
        // Stationary car with West chunk unloaded must still freeze (stock 3x3).
        BiPredicate<Integer, Integer> missingWest = (x, y) -> !(x == 9 && y == 10);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 0f, 0f, 0f, true, ALL_VALID, missingWest),
            "stationary missing W freezes");
        check(!VehicleChunkGuard.evalCorridor(10, 10, 3f, 5f, 0f, true, ALL_VALID, missingWest),
            "below 5 km/h keeps full 3x3");
        check(VehicleChunkGuard.evalCorridor(10, 10, 0f, 0f, 0f, true, ALL_VALID, ALL_VALID),
            "all 9 loaded passes");
    }

    private static void movingEastToleratesTrailingEdge() {
        // Moving East (+X) at 60 km/h: W (-1,0), NW (-1,-1), SW (-1,+1) are strictly rear trailing edge.
        BiPredicate<Integer, Integer> missingRearColumn = (x, y) -> x != 9;
        check(VehicleChunkGuard.evalCorridor(10, 10, 60f, 15f, 0f, true, ALL_VALID, missingRearColumn),
            "moving east tolerates missing trailing-edge rear column");
        // Missing N (10,9) or S (10,11) lateral chunk must STILL freeze.
        BiPredicate<Integer, Integer> missingNorth = (x, y) -> !(x == 10 && y == 9);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 60f, 15f, 0f, true, ALL_VALID, missingNorth),
            "moving east requires lateral N chunk");
    }

    private static void movingDiagonalProtectsForwardAndLateral() {
        // Moving NE (+X, -Z): (-1,0), (0,+1), (-1,+1) are rear trailing edge; (+1,-1), (+1,0), (0,-1), (+1,+1), (-1,-1) required.
        BiPredicate<Integer, Integer> missingRear = (x, y) -> !((x == 9 && y == 10) || (x == 10 && y == 11) || (x == 9 && y == 11));
        check(VehicleChunkGuard.evalCorridor(10, 10, 50f, 10f, -10f, true, ALL_VALID, missingRear),
            "moving NE tolerates trailing SW/W/S chunks");
        BiPredicate<Integer, Integer> missingLateralSE = (x, y) -> !(x == 11 && y == 11);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 50f, 10f, -10f, true, ALL_VALID, missingLateralSE),
            "moving NE protects lateral SE chunk");
    }

    private static void missingCenterAlwaysFreezes() {
        BiPredicate<Integer, Integer> missingCenter = (x, y) -> !(x == 10 && y == 10);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 120f, 30f, 0f, true, ALL_VALID, missingCenter),
            "missing center chunk always freezes even at 120 km/h");
    }

    private static void missingForwardAlwaysFreezes() {
        BiPredicate<Integer, Integer> missingEast = (x, y) -> !(x == 11 && y == 10);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 80f, 20f, 0f, true, ALL_VALID, missingEast),
            "missing forward chunk always freezes");
    }

    private static void remoteVehicleKeepsFullGrid() {
        BiPredicate<Integer, Integer> missingWest = (x, y) -> !(x == 9 && y == 10);
        check(!VehicleChunkGuard.evalCorridor(10, 10, 80f, 20f, 0f, false, ALL_VALID, missingWest),
            "remote vehicle uses stock 3x3");
    }

    private static void hoistSkipsSameFrameSameChunk() {
        VehicleChunkGuard.clear();
        Object car = new Object();
        long c10 = VehicleChunkGuard.packChunk(10, 10);
        check(!VehicleChunkGuard.shouldSkipCheck(car, 1, c10), "substep 0 runs check");
        check(VehicleChunkGuard.shouldSkipCheck(car, 1, c10), "substep 1 same chunk skips");
        check(VehicleChunkGuard.shouldSkipCheck(car, 1, c10), "substep 2 same chunk skips");
    }

    private static void hoistRechecksOnChunkCrossOrNextFrame() {
        VehicleChunkGuard.clear();
        Object car = new Object();
        long c10 = VehicleChunkGuard.packChunk(10, 10);
        long c11 = VehicleChunkGuard.packChunk(11, 10);
        check(!VehicleChunkGuard.shouldSkipCheck(car, 1, c10), "frame 1 chunk 10 runs");
        check(!VehicleChunkGuard.shouldSkipCheck(car, 1, c11), "frame 1 chunk cross 10->11 re-runs immediately");
        check(VehicleChunkGuard.shouldSkipCheck(car, 1, c11), "frame 1 chunk 11 again skips");
        check(!VehicleChunkGuard.shouldSkipCheck(car, 2, c11), "frame 2 re-runs");
        VehicleChunkGuard.clear();
        check(VehicleChunkGuard.trackedCount() == 0, "clear empties map");
    }

    private static void bytecodeRewritesVerifyAndCompose() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] ws = FastTest.bytes("zombie/core/physics/WorldSimulation.class");
        byte[] wsGuard = VehicleChunkGuard.rewriteWorldSim(ws, l);
        check(wsGuard != null && FastTransform.verifyError(wsGuard, l) == null,
            "WorldSimulation rewrite verifies: " + (wsGuard == null ? "null" : FastTransform.verifyError(wsGuard, l)));

        // Must compose cleanly with PhysicsStep.rewrite in BOTH orders!
        byte[] orderA = PhysicsStep.rewrite(wsGuard, l);
        check(orderA != null && FastTransform.verifyError(orderA, l) == null,
            "WorldSimulation guard->PhysicsStep verifies: " + (orderA == null ? "null" : FastTransform.verifyError(orderA, l)));
        byte[] wsPhys = PhysicsStep.rewrite(ws, l);
        byte[] orderB = VehicleChunkGuard.rewriteWorldSim(wsPhys, l);
        check(orderB != null && FastTransform.verifyError(orderB, l) == null,
            "WorldSimulation PhysicsStep->guard verifies: " + (orderB == null ? "null" : FastTransform.verifyError(orderB, l)));

        byte[] bv = FastTest.bytes("zombie/vehicles/BaseVehicle.class");
        byte[] bvGuard = VehicleChunkGuard.rewriteVehicle(bv, l);
        check(bvGuard != null && FastTransform.verifyError(bvGuard, l) == null,
            "BaseVehicle rewrite verifies: " + (bvGuard == null ? "null" : FastTransform.verifyError(bvGuard, l)));
        byte[] bvBoth = PhysicsStep.rewritePush(bvGuard, l);
        check(bvBoth != null && FastTransform.verifyError(bvBoth, l) == null,
            "BaseVehicle guard->PhysicsStep.rewritePush verifies");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}

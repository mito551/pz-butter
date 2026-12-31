package pzbutter;

/** Unit tests for VehicleEdgeHold (remoteVehicleEdgeHold). */
final class VehicleEdgeHoldTest {
    private VehicleEdgeHoldTest() {}

    static void run() {
        holdsWithinGraceWhileLoading();
        releasesAfterGraceWindow();
        resetsWhenSquareArrives();
        refusesWithoutPrevSquareOrLoadingChunk();
        respectsTrackedCapAndReset();
        System.out.println("ok vehicleEdgeHold");
    }

    static void holdsWithinGraceWhileLoading() {
        VehicleEdgeHold.reset();
        check(VehicleEdgeHold.decide(7, true, true, 1000L), "first miss starts hold");
        check(VehicleEdgeHold.decide(7, true, true, 1250L), "still held at 250 ms");
        check(VehicleEdgeHold.decide(7, true, true, 1499L), "still held at 499 ms");
        VehicleEdgeHold.reset();
    }

    static void releasesAfterGraceWindow() {
        VehicleEdgeHold.reset();
        check(VehicleEdgeHold.decide(9, true, true, 2000L), "starts hold");
        check(!VehicleEdgeHold.decide(9, true, true, 2500L), "expires at 500 ms");
        check(VehicleEdgeHold.trackedForTest() == 0, "entry removed on expiry");
        VehicleEdgeHold.reset();
    }

    static void resetsWhenSquareArrives() {
        VehicleEdgeHold.reset();
        check(VehicleEdgeHold.decide(11, true, true, 3000L), "first edge crossing");
        VehicleEdgeHold.clear(11);
        check(VehicleEdgeHold.trackedForTest() == 0, "cleared on sq arrival");
        check(VehicleEdgeHold.decide(11, true, true, 3600L), "fresh 500 ms window on next crossing");
        check(VehicleEdgeHold.decide(11, true, true, 4050L), "held within new window");
        VehicleEdgeHold.reset();
    }

    static void refusesWithoutPrevSquareOrLoadingChunk() {
        VehicleEdgeHold.reset();
        check(!VehicleEdgeHold.decide(12, false, true, 5000L), "no previous square: let vanilla run");
        check(!VehicleEdgeHold.decide(13, true, false, 5000L), "chunk not streaming: let vanilla run");
        check(VehicleEdgeHold.trackedForTest() == 0, "nothing recorded");
        // if chunk stops streaming mid-hold, drop immediately
        check(VehicleEdgeHold.decide(14, true, true, 5000L), "held while loading");
        check(!VehicleEdgeHold.decide(14, true, false, 5100L), "dropped once chunk is no longer loading");
        check(VehicleEdgeHold.trackedForTest() == 0, "removed when chunk stopped loading");
        VehicleEdgeHold.reset();
    }

    static void respectsTrackedCapAndReset() {
        VehicleEdgeHold.reset();
        for (int i = 0; i < VehicleEdgeHold.MAX_TRACKED; i++) {
            check(VehicleEdgeHold.decide(i, true, true, 10_000L), "accepts up to cap " + i);
        }
        check(!VehicleEdgeHold.decide(9999, true, true, 10_000L), "refuses above cap");
        VehicleEdgeHold.reset();
        check(VehicleEdgeHold.trackedForTest() == 0, "reset clears all entries");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

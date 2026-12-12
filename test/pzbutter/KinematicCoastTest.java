package pzbutter;

/** Unit tests for KinematicCoast: collision-free coast horizon math and safety boundaries. */
final class KinematicCoastTest {
    private KinematicCoastTest() {}

    static void run() {
        // Within 12 tiles of player -> never coast
        assert KinematicCoast.computeHorizon(3.0f, 0.05f, 10f * 10f) == 0;
        assert KinematicCoast.computeHorizon(3.0f, 0.05f, 12f * 12f) == 0;

        // Small safe radius (<1 tile) -> never coast
        assert KinematicCoast.computeHorizon(0.5f, 0.05f, 20f * 20f) == 0;

        // Fast sprinter (>MAX_STEP_PER_FRAME) -> never coast
        assert KinematicCoast.computeHorizon(3.0f, 0.40f, 20f * 20f) == 0;

        // Distant calm shambler (safeRadius=1.5, speed=0.10 tiles/frame) -> floor(1.5/0.10) = 15 frames
        assert KinematicCoast.computeHorizon(1.5f, 0.10f, 25f * 25f) == 15;

        // Distant stationary zombie -> clamped to MAX_HORIZON (20)
        assert KinematicCoast.computeHorizon(1.5f, 0.0f, 25f * 25f) == KinematicCoast.MAX_HORIZON;

        // Too-short horizon (<MIN_HORIZON=4) -> 0
        assert KinematicCoast.computeHorizon(1.0f, 0.24f, 25f * 25f) == 4;
        assert KinematicCoast.computeHorizon(1.0f, 0.25f, 25f * 25f) == 4;

        KinematicCoast.init();
    }
}

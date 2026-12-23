package pzbutter;

/** A2d: ordinary positions run, unusable ones are skipped, and nothing is skipped while off. Run with -ea. */
final class GrassTrailGuardTest {
    private GrassTrailGuardTest() {}

    static void run() {
        boolean was = GrassTrailGuard.guard.on;
        try {
            GrassTrailGuard.guard.on = true;
            assert !GrassTrailGuard.stamp(10900.5f, 9000f, 0f, 1.5f, 1f) : "map position";
            assert !GrassTrailGuard.track(-5f, 0f, 100000f, 100000f, 2f, 1f, 0f);
            for (float v : new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MAX_VALUE, Integer.MAX_VALUE}) {
                assert GrassTrailGuard.stamp(v, 0f, 0f, 0f, 0f) : v;
                assert GrassTrailGuard.track(0f, 0f, 0f, 0f, 0f, 0f, v) : v;
            }
            GrassTrailGuard.guard.on = false;
            assert !GrassTrailGuard.stamp(Float.NaN, 0f, 0f, 0f, 0f) : "off: stock";
        } finally { GrassTrailGuard.guard.on = was; }
    }
}

package pzbutter;

/** Unit tests for DrivingJoinFast: outdoor fast-driving recalc throttle decision and guard lifecycle. */
final class DrivingJoinFastTest {
    private DrivingJoinFastTest() {}

    static void run() {
        long t0 = 1_000_000_000L;
        assert !DrivingJoinFast.shouldSkipRecalc(false, t0 + 100_000_000L, t0) : "never skip on foot or slow";
        assert !DrivingJoinFast.shouldSkipRecalc(true, t0, 0L) : "first recalc always runs";
        assert DrivingJoinFast.shouldSkipRecalc(true, t0 + 100_000_000L, t0) : "skip within 500 ms cooldown";
        assert !DrivingJoinFast.shouldSkipRecalc(true, t0 + DrivingJoinFast.RECALC_COOLDOWN_NS, t0) : "runs after cooldown";
        DrivingJoinFast.init();
        DrivingJoinFast.flushPendingWake();
    }
}

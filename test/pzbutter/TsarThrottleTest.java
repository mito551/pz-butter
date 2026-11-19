package pzbutter;

/** KP-1: tsaranimations passes once per 5 minutes on a multiplayer client. Run with -ea. */
public final class TsarThrottleTest {
    private TsarThrottleTest() {}
    static final long S = 1_000_000_000L;

    public static void run() { firstPassesThenWaits(); otherKeysPass(); offPasses(); reloadClears(); nullKey(); }

    static void firstPassesThenWaits() {
        TsarThrottle.reset();
        assert !TsarThrottle.decide("tsaranimations", 10 * S, true) : "first request must pass";
        assert TsarThrottle.decide("tsaranimations", 11 * S, true) : "request 1 s later must be skipped";
        assert TsarThrottle.decide("tsaranimations", 309 * S, true) : "request 299 s later must be skipped";
        assert !TsarThrottle.decide("tsaranimations", 310 * S, true) : "request 300 s later must pass";
        assert TsarThrottle.decide("tsaranimations", 311 * S, true) : "the 300 s window restarts at the last pass";
    }
    static void otherKeysPass() {
        TsarThrottle.reset();
        for (int i = 0; i < 5; i++) assert !TsarThrottle.decide("otherTable", i * S, true) : "other keys are never skipped";
    }
    static void offPasses() {
        TsarThrottle.reset();
        assert !TsarThrottle.decide("tsaranimations", 1 * S, false) : "off: passes";
        assert !TsarThrottle.decide("tsaranimations", 2 * S, false) : "off: passes and records nothing";
        assert !TsarThrottle.decide("tsaranimations", 3 * S, true) : "first request after switching on passes";
    }
    static void reloadClears() {
        TsarThrottle.reset();
        TsarThrottle.decide("tsaranimations", 1 * S, true);
        Targets.recompute();   // a Lua reload or mod-list change
        assert !TsarThrottle.decide("tsaranimations", 2 * S, true) : "Targets.recompute must clear the throttle";
    }
    static void nullKey() {
        TsarThrottle.reset();
        assert !TsarThrottle.decide(null, 1 * S, true) : "null key passes";
    }
}

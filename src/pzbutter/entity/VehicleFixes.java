package pzbutter;

/**
 * Vehicle fixes (Plan 10a Task 1 and 4: gloveBoxFix, vehicleAnimIdleSkip). A vehicle whose GloveBox part has no item
 * container no longer throws when adding a key; parked vehicle parts skip unchanged animation updates
 * (horde/Cars; until 2026-12-28 a second one here, on by default, asked for a playing track, and a parked part has none).
 */
final class VehicleFixes {
    private VehicleFixes() {}

    static final Guard gloveGuard = Guard.auto("gloveBoxFix");
    static final Guard animGuard = Guard.auto("vehicleAnimIdleSkip");

    /** Calls skipped since start (or the last resetForTest). */
    static volatile long gloveSkipped;

    /** True iff the part exists but has no container: the only case stock would throw. Pure. */
    static boolean skipGloveBox(boolean partExists, boolean containerNull) {
        return partExists && containerNull;
    }

    static void resetForTest() {
        gloveGuard.on = false;
        animGuard.on = false;
        gloveSkipped = 0;
        pzbutter.horde.Cars.clear();
    }
}

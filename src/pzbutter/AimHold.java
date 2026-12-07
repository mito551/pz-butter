package pzbutter;

/**
 * aimHoldMs (SPEC 3.8): how long the right button is held before aiming starts. The game's Mouse.isRightDelay()
 * is !uiCaptured[1] && button down && held >= 0.15 s; this rewrites its answer with aimHoldMs. 150 is stock, so it only
 * applies when the value differs.
 */
final class AimHold {
    static final Guard guard = new Guard("aimHoldMs");
    static final class Cfg { static final int HOLD_MS = Settings.num("aimHoldMs"); }

    private AimHold() {}

    static void init() {
        guard.on = Settings.enabled && Settings.num("aimHoldMs") != 150;
    }

    /** As the game's check: not captured by UI, button down, held long enough. */
    static boolean delayed(boolean uiCaptured, boolean rightDown, float heldSeconds, int holdMs) {
        return !uiCaptured && rightDown && heldSeconds >= holdMs / 1000f;
    }
}

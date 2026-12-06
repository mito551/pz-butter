package pzbutter;

import zombie.vehicles.BaseVehicle;

/**
 * C2 (held): `StructuralVehicles.advance` keeps a rig awake while `Access.call(car, "getDriver")` is non-null, so a stopped
 * car with someone in it runs the full solver forever. During that sleep scan only (from `advance` entry to its
 * `StructuralTowing.wake` call), the getDriver read answers null when the engine is off and the driver gives no input
 * (spec C2), so the target's own parked-car rule applies: low velocity and no moving panel for 2 s, then sleep. Starting
 * the engine, steering, a pedal or the handbrake key reports the driver again and wakes the rig on the next step.
 */
public final class VhOccupiedSleep {
    public static final AddonGate gate = AddonGate.held(VhGateConfig.CFG, "occupiedSleep");
    /** The thread inside advance's sleep scan, else null: other threads' getDriver reads are never touched. */
    public static Thread scanning;

    private VhOccupiedSleep() {}

    public static boolean hide(boolean scanning, String name, Object driver, boolean quiet) {
        return scanning && driver != null && quiet && "getDriver".equals(name);
    }

    /** The driver's controls at rest: no steering, gas, reverse, brake or handbrake key. */
    public static boolean neutral(float steering, boolean forward, boolean backward, boolean brake, boolean handbrake) {
        return steering == 0f && !forward && !backward && !brake && !handbrake;
    }

    /** Engine off (no engine part counts as off, as the game's getEngineState says Idle for it) and no driver input. */
    public static boolean quiet(Object car) {
        if (!(car instanceof BaseVehicle v) || v.getEngineState() != BaseVehicle.engineStateTypes.Idle) return false;
        zombie.core.physics.CarController c = v.getController();
        if (c == null) return true;
        zombie.core.physics.CarController.ClientControls k = c.clientControls;
        return k == null || neutral(k.steering, k.forward, k.backward, k.brake, k.shift);
    }
}

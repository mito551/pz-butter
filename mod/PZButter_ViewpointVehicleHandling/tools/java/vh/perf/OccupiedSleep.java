package vh.perf;

import zombie.vehicles.BaseVehicle;

/**
 * C2 (held): `StructuralVehicles.advance` keeps a rig awake while `Access.call(car, "getDriver")` is non-null, so a stopped
 * car with someone in it runs the full solver forever. During that sleep scan only (from `advance` entry to its
 * `StructuralTowing.wake` call), the getDriver read answers null when the engine is off, so the target's own parked-car
 * rule applies: low velocity and no moving panel for 2 s, then sleep. Starting the engine reports the driver again and
 * wakes the rig on the next step.
 */
public final class OccupiedSleep {
    public static final Gate gate = Gate.held("occupiedSleep");
    /** Main thread only (advance runs there). */
    public static boolean scanning;

    private OccupiedSleep() {}

    public static boolean hide(boolean scanning, String name, Object driver, boolean engineOff) {
        return scanning && driver != null && engineOff && "getDriver".equals(name);
    }

    /** No engine part counts as off, as the game's getEngineState says Idle for it. */
    public static boolean engineOff(Object car) {
        return car instanceof BaseVehicle v && v.getEngineState() == BaseVehicle.engineStateTypes.Idle;
    }
}

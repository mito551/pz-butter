package pzbutter;

import java.util.List;
import java.util.function.IntSupplier;

/**
 * pressureLadder (Plan 38 T23, off; measured before any default): the governors step in one fixed order instead of each on
 * its own. Under load a governor steps down only once every governor before it in {@link #ORDER} is at its last rung; when
 * calm it steps back up only once every governor after it is back at rung 0. Each keeps its own load signal and rules; this
 * only orders them. A governor that is not running does not block the others. Off: every step is allowed, as before.
 * <p>Not in the order yet: Viewpoint's quality knobs (an add-on jar) and the bake budget (it halves and grows, no rungs).
 */
final class PressureLadder {
    private PressureLadder() {}

    static final Guard guard = new Guard("pressureLadder");

    /** A governor: its place, whether it runs now, its rung and last rung (0 = stock). */
    record Member(String name, java.util.function.BooleanSupplier running, IntSupplier rung, IntSupplier last) {}

    /** Cheapest visible loss first (Plan 38 T23). */
    static volatile List<Member> ORDER = List.of(
        new Member("quality", () -> Quality.guard.on, Quality::tier, () -> Governor.TIERS - 1),
        new Member("gpuPstate", () -> GpuPstate.guard.on, () -> Math.max(0, GpuPstate.currentLevel - 1), () -> Math.max(0, GpuPstate.maxSeen - 1)));

    /** May this governor step down (towards less quality or more power)? */
    static boolean mayDown(String name) {
        if (!guard.on) return true;
        for (Member m : ORDER) {
            if (m.name().equals(name)) return true;
            if (m.running().getAsBoolean() && m.rung().getAsInt() < m.last().getAsInt()) return false;
        }
        return true;
    }

    /** May this governor step back up? */
    static boolean mayUp(String name) {
        if (!guard.on) return true;
        boolean after = false;
        for (Member m : ORDER) {
            if (after && m.running().getAsBoolean() && m.rung().getAsInt() > 0) return false;
            if (m.name().equals(name)) after = true;
        }
        return true;
    }
}

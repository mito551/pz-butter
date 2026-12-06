package pzbutter;

import java.util.List;
import java.util.function.IntSupplier;

/**
 * pressureLadder (Plan 38 T23; Plan 39 C5: part of its unit, so on): the governors step in one fixed order instead of each on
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

    /** One quality step: registered by the unit that owns it, applied cheapest first, undone in reverse. */
    record Rung(String name, int cost, Runnable apply, Runnable undo) {}

    private static final java.util.ArrayList<Rung> RUNGS = new java.util.ArrayList<>();
    private static int applied;

    /** A unit registers its quality step at init. Kept sorted by cost (stable: equal costs keep their registration order). */
    static synchronized void rung(String name, int cost, Runnable apply, Runnable undo) {
        int at = RUNGS.size();
        while (at > 0 && RUNGS.get(at - 1).cost() > cost) at--;
        RUNGS.add(at, new Rung(name, cost, apply, undo));
    }

    /** The player allows the game to look worse under load (option qualityMayLower). */
    static boolean mayLower() { return Settings.flag("qualityMayLower"); }

    /** Under load: applies the next rung. False when none is left or lowering is not allowed. */
    static synchronized boolean lower() {
        if (!mayLower() || applied >= RUNGS.size()) return false;
        RUNGS.get(applied++).apply().run();
        return true;
    }

    /** When calm: undoes the last applied rung. False when none is applied. */
    static synchronized boolean raise() {
        if (applied == 0) return false;
        RUNGS.get(--applied).undo().run();
        return true;
    }

    static synchronized void clearRungsForTest() { RUNGS.clear(); applied = 0; }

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

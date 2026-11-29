package vh.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
public final class Patches {
    private Patches() {}

    /** P3. No Java caller; the Lua sender skips a null. */
    @Patch(className = "wt.immersive.StructuralNetwork", methodName = "capture")
    public static class Capture {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Return(readOnly = false) String ret) {
            try {
                if (StateDedup.gate.on && ret != null && car != null) ret = StateDedup.filter(car, ret, System.nanoTime() / 1_000_000);   // monotonic: a wall-clock step cannot hold a state back
            } catch (Throwable t) { StateDedup.gate.fail(t); }
        }
    }

    /**
     * C1. A zero draw repeating the previous zero draw on the same program is skipped once proven; until then it runs and
     * the program's uniform cache is compared before and after. "s" = skipped, "z" = zero draw, "c" = cache before (checking).
     */
    @Patch(className = "wt.immersive.SoftBody", methodName = "uniforms")
    public static class Uniforms {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object draws, @Patch.Argument(2) int index,
                                    @Patch.Local("z") boolean z, @Patch.Local("c") Object c, @Patch.Local("s") boolean s) {
            try {
                if (!DrawGate.gate.on || program == null) return false;
                z = DrawGate.zero(draws, index);
                if (!DrawGate.repeat(program, z)) return false;
                if (DrawGate.check.proven() && DrawGate.skipThis()) { s = true; return true; }
                c = UniformState.capture(program);
                if (c == null) DrawGate.gate.off("no uniform cache on " + program.getClass().getName());
                return false;
            } catch (Throwable t) { DrawGate.gate.fail(t); z = false; c = null; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object program, @Patch.Argument(1) Object draws, @Patch.Argument(2) int index,
                                @Patch.Local("z") boolean z, @Patch.Local("c") Object c, @Patch.Local("s") boolean s) {
            try {
                if (s || program == null || !DrawGate.gate.on) return;
                if (c != null) DrawGate.check.observe(UniformState.same(c, UniformState.capture(program)));
                // zero again after the body: a binding or snapshot that appeared mid-call means the body may have written
                // the deformation uniforms, so the next zero draw must run (rare: zero calls that run are few)
                DrawGate.record(program, z && DrawGate.zero(draws, index));
            } catch (Throwable t) { DrawGate.gate.fail(t); }
        }
    }

    /** C2 (held): the sleep scan window opens at advance entry ... */
    @Patch(className = "wt.immersive.StructuralVehicles", methodName = "advance")
    public static class SleepScanOpen {
        @Patch.OnEnter
        public static void enter() {
            try { OccupiedSleep.scanning = OccupiedSleep.gate.on ? Thread.currentThread() : null; }
            catch (Throwable t) { OccupiedSleep.gate.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { OccupiedSleep.scanning = null; }
            catch (Throwable t) { OccupiedSleep.gate.fail(t); }
        }
    }

    /** C2: ... and closes when advance hands the awake flags to StructuralTowing.wake, right after the scan. */
    @Patch(className = "wt.immersive.StructuralTowing", methodName = "wake")
    public static class SleepScanClose {
        @Patch.OnEnter
        public static void enter() {
            try { OccupiedSleep.scanning = null; }
            catch (Throwable t) { OccupiedSleep.gate.fail(t); }
        }
    }

    /** C2: inside the window, the scan's getDriver read answers null for an engine-off car with no driver input. Both Access.call overloads bind 0 and 1. */
    @Patch(className = "wt.immersive.Access", methodName = "call")
    public static class SleepDriver {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Argument(1) String name, @Patch.Return(readOnly = false) Object ret) {
            if (OccupiedSleep.scanning != Thread.currentThread()) return;
            try {
                if (OccupiedSleep.hide(true, name, ret, OccupiedSleep.quiet(car))) ret = null;
            } catch (Throwable t) { OccupiedSleep.gate.fail(t); }
        }
    }

    /**
     * C4 (held): the four door changes Atmospherics counts, hooked by the same names with the same plain OnExit, so each of
     * its bumps pairs with one event here.
     */
    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "setOpen")
    public static class DoorSetOpen {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.IsoObject door) {
            if (!DoorFilter.gate.on) return;
            try { DoorFilter.door(door); } catch (Throwable t) { DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "toggleDoubleDoor")
    public static class DoorDouble {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) zombie.iso.IsoObject door) {
            if (!DoorFilter.gate.on) return;
            try { DoorFilter.door(door); } catch (Throwable t) { DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoThumpable", methodName = "ToggleDoorActual")
    public static class DoorThumpable {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.IsoObject door) {
            if (!DoorFilter.gate.on) return;
            try { DoorFilter.door(door); } catch (Throwable t) { DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "wt.atmospherics.world.DoorPhysics", methodName = "dirty")
    public static class DoorDirty {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object entry) {
            if (!DoorFilter.gate.on) return;
            try { DoorFilter.entry(entry); } catch (Throwable t) { DoorFilter.gate.fail(t); }
        }
    }

    /** C4: the vehicle mod reads the filtered generation. */
    @Patch(className = "wt.immersive.WeatherLink", methodName = "doorGeneration")
    public static class DoorGeneration {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret) {
            if (!DoorFilter.gate.on) return;
            try { ret = DoorFilter.it.read(ret); } catch (Throwable t) { DoorFilter.gate.fail(t); }
        }
    }
}

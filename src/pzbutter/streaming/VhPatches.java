package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
@Uses({"modViewpointVehicleHandling"})
@On(Threads.Kind.ANY)
public final class VhPatches {
    private VhPatches() {}

    /** P3. No Java caller; the Lua sender skips a null. */
    @Patch(className = "wt.immersive.StructuralNetwork", methodName = "capture")
    public static class Capture {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Return(readOnly = false) String ret) {
            try {
                if (VhStateDedup.gate.on && ret != null && car != null) ret = VhStateDedup.filter(car, ret, System.nanoTime() / 1_000_000);   // monotonic: a wall-clock step cannot hold a state back
            } catch (Throwable t) { VhStateDedup.gate.fail(t); }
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
                if (!VhDrawGate.gate.on || program == null) return false;
                z = VhDrawGate.zero(draws, index);
                if (!VhDrawGate.repeat(program, z)) return false;
                if (VhDrawGate.check.proven() && VhDrawGate.skipThis()) { s = true; return true; }
                c = VhUniformState.capture(program);
                if (c == null) VhDrawGate.gate.off("no uniform cache on " + program.getClass().getName());
                return false;
            } catch (Throwable t) { VhDrawGate.gate.fail(t); z = false; c = null; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object program, @Patch.Argument(1) Object draws, @Patch.Argument(2) int index,
                                @Patch.Local("z") boolean z, @Patch.Local("c") Object c, @Patch.Local("s") boolean s) {
            try {
                if (s || program == null || !VhDrawGate.gate.on) return;
                if (c != null) VhDrawGate.check.observe(VhUniformState.same(c, VhUniformState.capture(program)));
                // zero again after the body: a binding or snapshot that appeared mid-call means the body may have written
                // the deformation uniforms, so the next zero draw must run (rare: zero calls that run are few)
                VhDrawGate.record(program, z && VhDrawGate.zero(draws, index));
            } catch (Throwable t) { VhDrawGate.gate.fail(t); }
        }
    }

    /** C2 (held): the sleep scan window opens at advance entry ... */
    @Patch(className = "wt.immersive.StructuralVehicles", methodName = "advance")
    public static class SleepScanOpen {
        @Patch.OnEnter
        public static void enter() {
            try { VhOccupiedSleep.scanning = VhOccupiedSleep.gate.on ? Thread.currentThread() : null; }
            catch (Throwable t) { VhOccupiedSleep.gate.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            try { VhOccupiedSleep.scanning = null; }
            catch (Throwable t) { VhOccupiedSleep.gate.fail(t); }
        }
    }

    /** C2: ... and closes when advance hands the awake flags to StructuralTowing.wake, right after the scan. */
    @Patch(className = "wt.immersive.StructuralTowing", methodName = "wake")
    public static class SleepScanClose {
        @Patch.OnEnter
        public static void enter() {
            try { VhOccupiedSleep.scanning = null; }
            catch (Throwable t) { VhOccupiedSleep.gate.fail(t); }
        }
    }

    /** C2: inside the window, the scan's getDriver read answers null for an engine-off car with no driver input. Both Access.call overloads bind 0 and 1. */
    @Patch(className = "wt.immersive.Access", methodName = "call")
    public static class SleepDriver {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Argument(1) String name, @Patch.Return(readOnly = false) Object ret) {
            if (VhOccupiedSleep.scanning != Thread.currentThread()) return;
            try {
                if (VhOccupiedSleep.hide(true, name, ret, VhOccupiedSleep.quiet(car))) ret = null;
            } catch (Throwable t) { VhOccupiedSleep.gate.fail(t); }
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
            if (!VhDoorFilter.gate.on) return;
            try { VhDoorFilter.door(door); } catch (Throwable t) { VhDoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "toggleDoubleDoor")
    public static class DoorDouble {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) zombie.iso.IsoObject door) {
            if (!VhDoorFilter.gate.on) return;
            try { VhDoorFilter.door(door); } catch (Throwable t) { VhDoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoThumpable", methodName = "ToggleDoorActual")
    public static class DoorThumpable {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.IsoObject door) {
            if (!VhDoorFilter.gate.on) return;
            try { VhDoorFilter.door(door); } catch (Throwable t) { VhDoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "wt.atmospherics.world.DoorPhysics", methodName = "dirty")
    public static class DoorDirty {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object entry) {
            if (!VhDoorFilter.gate.on) return;
            try { VhDoorFilter.entry(entry); } catch (Throwable t) { VhDoorFilter.gate.fail(t); }
        }
    }

    /** C4: the vehicle mod reads the filtered generation. */
    @Patch(className = "wt.immersive.WeatherLink", methodName = "doorGeneration")
    public static class DoorGeneration {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret) {
            if (!VhDoorFilter.gate.on) return;
            try { ret = VhDoorFilter.it.read(ret); } catch (Throwable t) { VhDoorFilter.gate.fail(t); }
        }
    }
}

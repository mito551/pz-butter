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
                if (VhState.Dedup.gate.on && ret != null && car != null) ret = VhState.Dedup.filter(car, ret, System.nanoTime() / 1_000_000);
            } catch (Throwable t) { VhState.Dedup.gate.fail(t); }
        }
    }

    /** C1. A zero draw repeating the previous zero draw on the same program is skipped once proven. */
    @Patch(className = "wt.immersive.SoftBody", methodName = "uniforms")
    public static class Uniforms {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object draws, @Patch.Argument(2) int index,
                                    @Patch.Local("z") boolean z, @Patch.Local("c") Object c, @Patch.Local("s") boolean s) {
            try {
                if (!VhState.DrawGate.gate.on || program == null) return false;
                z = VhState.DrawGate.zero(draws, index);
                if (!VhState.DrawGate.repeat(program, z)) return false;
                if (VhState.DrawGate.check.proven() && VhState.DrawGate.skipThis()) { s = true; return true; }
                c = VhState.UniformState.capture(program);
                if (c == null) VhState.DrawGate.gate.off("no uniform cache on " + program.getClass().getName());
                return false;
            } catch (Throwable t) { VhState.DrawGate.gate.fail(t); z = false; c = null; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object program, @Patch.Argument(1) Object draws, @Patch.Argument(2) int index,
                                @Patch.Local("z") boolean z, @Patch.Local("c") Object c, @Patch.Local("s") boolean s) {
            try {
                if (s || program == null || !VhState.DrawGate.gate.on) return;
                if (c != null) VhState.DrawGate.check.observe(VhState.UniformState.same(c, VhState.UniformState.capture(program)));
                VhState.DrawGate.record(program, z && VhState.DrawGate.zero(draws, index));
            } catch (Throwable t) { VhState.DrawGate.gate.fail(t); }
        }
    }

    /** C2: the sleep scan window opens at advance entry ... */
    @Patch(className = "wt.immersive.StructuralVehicles", methodName = "advance")
    @Uses({"modViewpointVehicleHandling", "devImmersiveProbe"})
    public static class SleepScanOpen {
        @Patch.OnEnter
        public static void enter() {
            try { VhState.OccupiedSleep.scanning = VhState.OccupiedSleep.gate.on ? Thread.currentThread() : null; }
            catch (Throwable t) { VhState.OccupiedSleep.gate.fail(t); }
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit(@Patch.Argument(0) double dt) {
            try { VhState.OccupiedSleep.scanning = null; }
            catch (Throwable t) { VhState.OccupiedSleep.gate.fail(t); }
            if (VhState.Wedged.gate.on) {
                try { VhState.Wedged.after(dt); } catch (Throwable t) { VhState.Wedged.gate.fail(t); }
            }
            try { ImmersiveProbe.after(dt); } catch (Throwable t) { }   // @dev
        }
    }

    /** C2: ... and closes when advance hands the awake flags to StructuralTowing.wake, right after the scan. */
    @Patch(className = "wt.immersive.StructuralTowing", methodName = "wake")
    public static class SleepScanClose {
        @Patch.OnEnter
        public static void enter() {
            try { VhState.OccupiedSleep.scanning = null; }
            catch (Throwable t) { VhState.OccupiedSleep.gate.fail(t); }
        }
    }

    /** C2: inside the window, the scan's getDriver read answers null for a parked car (engine off or running) with no driver input. */
    @Patch(className = "wt.immersive.Access", methodName = "call")
    public static class SleepDriver {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object car, @Patch.Argument(1) String name, @Patch.Return(readOnly = false) Object ret) {
            if (VhState.OccupiedSleep.scanning != Thread.currentThread()) return;
            try {
                if (VhState.OccupiedSleep.hide(true, name, ret, VhState.OccupiedSleep.quiet(car))) ret = null;
            } catch (Throwable t) { VhState.OccupiedSleep.gate.fail(t); }
        }
    }

    /** C-481: the rest of a wedged car is not undone by a door that hangs still. */
    @Patch(className = "wt.immersive.VehiclePanels", methodName = "moving")
    public static class DoorsStand {
        @Patch.OnExit
        public static void exit(@Patch.This Object doors, @Patch.Return(readOnly = false) boolean moving) {
            if (!moving || !VhState.Wedged.gate.on) return;
            try { if (VhState.Wedged.stands(doors)) moving = false; } catch (Throwable t) { VhState.Wedged.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "setOpen")
    public static class DoorSetOpen {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.IsoObject door) {
            if (!VhState.DoorFilter.gate.on) return;
            try { VhState.DoorFilter.door(door); } catch (Throwable t) { VhState.DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoDoor", methodName = "toggleDoubleDoor")
    public static class DoorDouble {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) zombie.iso.IsoObject door) {
            if (!VhState.DoorFilter.gate.on) return;
            try { VhState.DoorFilter.door(door); } catch (Throwable t) { VhState.DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "zombie.iso.objects.IsoThumpable", methodName = "ToggleDoorActual")
    public static class DoorThumpable {
        @Patch.OnExit
        public static void exit(@Patch.This zombie.iso.IsoObject door) {
            if (!VhState.DoorFilter.gate.on) return;
            try { VhState.DoorFilter.door(door); } catch (Throwable t) { VhState.DoorFilter.gate.fail(t); }
        }
    }

    @Patch(className = "wt.atmospherics.world.DoorPhysics", methodName = "dirty")
    public static class DoorDirty {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object entry) {
            if (!VhState.DoorFilter.gate.on) return;
            try { VhState.DoorFilter.entry(entry); } catch (Throwable t) { VhState.DoorFilter.gate.fail(t); }
        }
    }

    /** C4: the vehicle mod reads the filtered generation. */
    @Patch(className = "wt.immersive.WeatherLink", methodName = "doorGeneration")
    public static class DoorGeneration {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret) {
            if (!VhState.DoorFilter.gate.on) return;
            try { ret = VhState.DoorFilter.it.read(ret); } catch (Throwable t) { VhState.DoorFilter.gate.fail(t); }
        }
    }
}

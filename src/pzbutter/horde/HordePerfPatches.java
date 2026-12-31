package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.Core;
import zombie.iso.IsoWorld;

/**
 * The perf module's hooks as ZombieBuddy patch holders (pz-horde's PerfModule; the call-site swaps live in HordePerfRewrites, the
 * Event.trigger replacement in LuaPatches' Trigger holder). A false answer runs the game's own body; every shim catches into
 * Events.guard.
 */
@pzbutter.Uses({"hordePerf", "hordeMask"})
@pzbutter.On(pzbutter.Threads.Kind.ANY)
public final class HordePerfPatches {
    private HordePerfPatches() {}

    /** The perf module's world-exit registrations. */
    public static void init() {
        Events.guard.on = pzbutter.Settings.hordeArmed("hordePerf");
        Panels.init(); Mask.init(); Blood.init(); Pack.init(); Dolls.init();
    }

    // ---- the UI's frame rate ----

    @Patch(className = "zombie.core.Core", methodName = "StartFrameUI")
    public static class StartFrameUI {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.This Object c) {
            if (!Sched.perfOn) return;
            try { if (Ui.begin(ret, (Core) c)) ret = true; } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.core.Core", methodName = "EndFrameUI")
    @pzbutter.Uses({"joinProgressBar", "hordePerf"})
    public static class EndFrameUI {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            pzbutter.JoinStall.draw();
            if (!Sched.perfOn) return;
            try { Ui.end((Core) self); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }


    // ---- vehicles: standing parts' bones ----


    // ---- the weather mask ----

    @Patch(className = "zombie.iso.weather.fx.WeatherFxMask", methodName = "drawFxMask")
    public static class MaskDraw {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int p, @Patch.Local("skip") boolean skip) {
            try {
                skip = Sched.perfOn && pzbutter.Settings.flag("hordeMask") && Mask.draw(p).booleanValue();
                return skip;
            } catch (Throwable t) { Events.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) int p, @Patch.Local("skip") boolean skip) {
            if (skip || !Sched.perfOn) return;
            try { if (pzbutter.Settings.flag("hordeMask")) Mask.drawn(p); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    // ---- blood ----


    // ---- mannequins ----

    @Patch(className = "zombie.iso.objects.IsoMannequin", methodName = "syncModel")
    public static class DollsSync {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) {
            if (!Sched.perfOn) return;
            try { Dolls.sync((zombie.iso.objects.IsoMannequin) self); } catch (Throwable t) { Events.guard.fail(t); }
        }
    }

    // ---- early: loads moved out of sight ----



}

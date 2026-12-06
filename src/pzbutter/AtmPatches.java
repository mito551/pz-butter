package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;

/** One advice class per item; nothing else. Every body is swallowed on failure. Only the target's real methods are patched, never its own advice classes. */
@Uses({"modViewpointAtmospherics"})
@On(Threads.Kind.ANY)
public final class AtmPatches {
    private AtmPatches() {}

    /** AtmFrame counter for P1 and P11. If Viewpoint calls set more than once a frame, those items only save less. */
    @Patch(className = "viewpoint.render.FrameUniforms", methodName = "set")
    public static class FrameTick {
        @Patch.OnEnter
        public static void enter() {
            try { AtmFrame.next(); } catch (Throwable t) { /* never throws */ }
        }
    }

    /* P1 (held): per-bind uniform handlers once per program per frame. CurtainWind.apply is not patched (it binds the window texture unit).
     * strictMatch with the full argument list: SnowLighting.use(Object) and SnowColour.use(Object) call the 2-argument overload,
     * and an advice on both would record the program in the outer call and skip the inner, real upload. */
    @Patch(className = "wt.atmospherics.FoliageWind", methodName = "use", strictMatch = true)
    public static class FoliageUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return AtmUniformOnce.skip(AtmUniformOnce.FOLIAGE, program, AtmFrame.no); } catch (Throwable t) { AtmUniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.Clouds", methodName = "use", strictMatch = true)
    public static class CloudsUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program) {
            try { return AtmUniformOnce.skip(AtmUniformOnce.CLOUDS, program, AtmFrame.no); } catch (Throwable t) { AtmUniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.SnowLighting", methodName = "use", strictMatch = true)
    public static class LightingUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return AtmUniformOnce.skip(AtmUniformOnce.LIGHTING, program, AtmFrame.no); } catch (Throwable t) { AtmUniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.TreeShader", methodName = "use", strictMatch = true)
    public static class TreesUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return AtmUniformOnce.skip(AtmUniformOnce.TREES, program, AtmFrame.no); } catch (Throwable t) { AtmUniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.SnowColour", methodName = "use", strictMatch = true)
    public static class ColourUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return AtmUniformOnce.skip(AtmUniformOnce.COLOUR, program, AtmFrame.no); } catch (Throwable t) { AtmUniformOnce.gate.fail(t); return false; }
        }
    }

    /** P3 (held): capture keyed on simulation tick, cell and epoch. */
    @Patch(className = "wt.atmospherics.world.Renderer", methodName = "capture", strictMatch = true)
    public static class Capture {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object frame, @Patch.Local("s") boolean s) {
            try { s = AtmCaptureGate.enter(); return s; } catch (Throwable t) { AtmCaptureGate.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Local("s") boolean s) {
            try { if (!s) AtmCaptureGate.exit(); } catch (Throwable t) { AtmCaptureGate.gate.fail(t); }
        }
    }

    /* P6 (held): drift rebuild when its inputs change, at least every 2 s. */
    @Patch(className = "wt.atmospherics.SnowDrifts", methodName = "rebuild", strictMatch = true)
    public static class DriftsTop {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object sim, @Patch.Local("s") boolean s) {
            try { s = AtmDriftGate.enter(false, self, sim); return s; } catch (Throwable t) { AtmDriftGate.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object sim, @Patch.Local("s") boolean s) {
            try { if (!s) AtmDriftGate.exit(false, self, sim); } catch (Throwable t) { AtmDriftGate.gate.fail(t); }
        }
    }

    @Patch(className = "wt.atmospherics.world.SnowDrifts", methodName = "rebuild", strictMatch = true)
    public static class DriftsWorld {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object sim, @Patch.Local("s") boolean s) {
            try { s = AtmDriftGate.enter(true, self, sim); return s; } catch (Throwable t) { AtmDriftGate.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object sim, @Patch.Local("s") boolean s) {
            try { if (!s) AtmDriftGate.exit(true, self, sim); } catch (Throwable t) { AtmDriftGate.gate.fail(t); }
        }
    }

    /** P7 (held): the top-level simulation tick about 30 times a second. */
    @Patch(className = "wt.atmospherics.Main", methodName = "tick", strictMatch = true)
    public static class Tick {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return AtmTickRate.skip(System.nanoTime()); } catch (Throwable t) { AtmTickRate.gate.fail(t); return false; }
        }
    }

    /* P8: Access.type cache, checked against the original's first 5000 answers. Until proven the original runs and its answer is compared. */
    @Patch(className = "wt.atmospherics.Access", methodName = "type", strictMatch = true)
    public static class TypeTop {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String name, @Patch.Local("c") Class<?> c, @Patch.Local("s") boolean s) {
            try {
                if (!AtmTypeCache.TOP.gate.on) return false;
                c = AtmTypeCache.TOP.get(name);
                s = c != null && AtmTypeCache.TOP.check.proven();
                return s;
            } catch (Throwable t) { AtmTypeCache.TOP.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @Patch.Return(readOnly = false) Class<?> ret,
                                @Patch.Local("c") Class<?> c, @Patch.Local("s") boolean s) {
            if (s) { ret = c; return; }
            try {
                if (!AtmTypeCache.TOP.gate.on || ret == null) return;
                if (c != null) AtmTypeCache.TOP.check.observe(c == ret);
                AtmTypeCache.TOP.put(name, ret);
            } catch (Throwable t) { AtmTypeCache.TOP.gate.fail(t); }
        }
    }

    @Patch(className = "wt.atmospherics.world.Access", methodName = "type", strictMatch = true)
    public static class TypeWorld {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String name, @Patch.Local("c") Class<?> c, @Patch.Local("s") boolean s) {
            try {
                if (!AtmTypeCache.WORLD.gate.on) return false;
                c = AtmTypeCache.WORLD.get(name);
                s = c != null && AtmTypeCache.WORLD.check.proven();
                return s;
            } catch (Throwable t) { AtmTypeCache.WORLD.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @Patch.Return(readOnly = false) Class<?> ret,
                                @Patch.Local("c") Class<?> c, @Patch.Local("s") boolean s) {
            if (s) { ret = c; return; }
            try {
                if (!AtmTypeCache.WORLD.gate.on || ret == null) return;
                if (c != null) AtmTypeCache.WORLD.check.observe(c == ret);
                AtmTypeCache.WORLD.put(name, ret);
            } catch (Throwable t) { AtmTypeCache.WORLD.gate.fail(t); }
        }
    }

    /** P9: the original's own early-out tests before its Main lock. */
    @Patch(className = "wt.atmospherics.world.SnowActors", methodName = "capture", strictMatch = true)
    public static class ActorsCapture {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object model, @Patch.Argument(1) Object character,
                                    @Patch.Argument(2) Object tag, @Patch.Argument(3) boolean flag) {
            try { return AtmActorsEarlyOut.enter(character, tag, flag); } catch (Throwable t) { AtmActorsEarlyOut.gate.fail(t); return false; }
        }
    }

    /** P10 (held). Until proven the original runs and its answer is compared; "skipped" is carried so a gate change mid-call cannot lose the answer. */
    @Patch(className = "wt.atmospherics.world.SnowMotion", methodName = "animationCondition", strictMatch = true)
    public static class AnimCondition {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object cond, @Patch.Argument(1) Object chr, @Patch.Argument(2) boolean result,
                                    @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (!AtmAnimCond.gate.on) return false;
                p = AtmAnimCond.predictsUnchanged(chr instanceof IsoPlayer);
                s = p && AtmAnimCond.check.proven();
                return s;
            } catch (Throwable t) { AtmAnimCond.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(2) boolean result, @Patch.Return(readOnly = false) boolean ret,
                                @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (s) ret = result;
                else if (p) AtmAnimCond.check.observe(ret == result);
            } catch (Throwable t) { AtmAnimCond.gate.fail(t); }
        }
    }
}

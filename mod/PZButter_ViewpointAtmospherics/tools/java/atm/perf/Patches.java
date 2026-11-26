package atm.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** One advice class per item; nothing else. Every body is swallowed on failure. Only the target's real methods are patched, never its own advice classes. */
public final class Patches {
    private Patches() {}

    /** Frame counter for P1 and P11. If Viewpoint calls set more than once a frame, those items only save less. */
    @Patch(className = "viewpoint.render.FrameUniforms", methodName = "set")
    public static class FrameTick {
        @Patch.OnEnter
        public static void enter() {
            try { Frame.next(); } catch (Throwable t) { /* never throws */ }
        }
    }

    /* P1 (held): per-bind uniform handlers once per program per frame. CurtainWind.apply is not patched (it binds the window texture unit).
     * strictMatch with the full argument list: SnowLighting.use(Object) and SnowColour.use(Object) call the 2-argument overload,
     * and an advice on both would record the program in the outer call and skip the inner, real upload. */
    @Patch(className = "wt.atmospherics.FoliageWind", methodName = "use", strictMatch = true)
    public static class FoliageUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return UniformOnce.skip(UniformOnce.FOLIAGE, program, Frame.no); } catch (Throwable t) { UniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.Clouds", methodName = "use", strictMatch = true)
    public static class CloudsUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program) {
            try { return UniformOnce.skip(UniformOnce.CLOUDS, program, Frame.no); } catch (Throwable t) { UniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.SnowLighting", methodName = "use", strictMatch = true)
    public static class LightingUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return UniformOnce.skip(UniformOnce.LIGHTING, program, Frame.no); } catch (Throwable t) { UniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.TreeShader", methodName = "use", strictMatch = true)
    public static class TreesUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return UniformOnce.skip(UniformOnce.TREES, program, Frame.no); } catch (Throwable t) { UniformOnce.gate.fail(t); return false; }
        }
    }

    @Patch(className = "wt.atmospherics.world.SnowColour", methodName = "use", strictMatch = true)
    public static class ColourUse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object program, @Patch.Argument(1) Object arg1) {
            try { return UniformOnce.skip(UniformOnce.COLOUR, program, Frame.no); } catch (Throwable t) { UniformOnce.gate.fail(t); return false; }
        }
    }
}

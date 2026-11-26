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
}

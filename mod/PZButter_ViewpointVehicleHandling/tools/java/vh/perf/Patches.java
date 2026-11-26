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
                if (StateDedup.gate.on && ret != null && car != null) ret = StateDedup.filter(car, ret, System.currentTimeMillis());
            } catch (Throwable t) { StateDedup.gate.fail(t); }
        }
    }
}

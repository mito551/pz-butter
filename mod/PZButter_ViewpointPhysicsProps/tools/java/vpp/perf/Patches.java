package vpp.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
public final class Patches {
    private Patches() {}

    /** P2 */
    @Patch(className = "vpp.Render", methodName = "follow")
    public static class RenderFollow {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object md, @Patch.Argument(1) int n, @Patch.Argument(2) Object key) {
            try { return Follow.call(md, n, key); } catch (Throwable t) { Follow.gate.fail(t); return false; }
        }
    }
}

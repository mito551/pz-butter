package ws.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** One holder per item. Every advice body swallows failures: it never reaches Wind Sway's code. */
public final class Patches {
    private Patches() {}

    @Patch(className = "viewpointwind.WindSound", methodName = "setLayer")
    public static class SetLayer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int i, @Patch.Argument(1) String name, @Patch.Argument(2) float vol) {
            try { return WindSound.skipLayer(i, name, vol); } catch (Throwable t) { WindSound.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpointwind.WindSound", methodName = "setTree")
    public static class SetTree {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int i, @Patch.Argument(1) String name, @Patch.Argument(2) float x,
                                    @Patch.Argument(3) float y, @Patch.Argument(4) float z, @Patch.Argument(5) float vol) {
            try { return WindSound.skipTree(i, name, x, y, z, vol); } catch (Throwable t) { WindSound.gate.fail(t); return false; }
        }
    }

    @Patch(className = "viewpointwind.WindSound", methodName = "stopAll")
    public static class StopAll {
        @Patch.OnEnter
        public static void enter() { try { WindSound.forget(); } catch (Throwable t) { WindSound.gate.fail(t); } }
    }

    /** Held (off unless -Dpzbutter.ws.shadowRate=true). */
    @Patch(className = "viewpointwind.WindSway", methodName = "shadowLayer")
    public static class ShadowLayer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) int index) {
            if (!ShadowRate.gate.on) return false;
            try { return ShadowRate.skip(index); } catch (Throwable t) { ShadowRate.gate.fail(t); return false; }
        }
    }

    /* P2: the leaf scan's cover grid is filled from a per-block cache; held until the in-game check (cover bytes equal to a stock scan). */
    @Patch(className = "viewpointwind.LeafFall", methodName = "coverRows")
    public static class CoverRows {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int from, @Patch.Argument(1) int to) {
            return CoverCache.skip(from, to);
        }
    }
}

package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * grassTrailGuard (A2d, SPEC 6.8.3): Grassier Grass rasterises a stamp or a track with integer loops over float positions; a
 * position that is not a number or far outside any map gives a loop that does not end. Such a call is skipped.
 */
public final class GrassTrailGuard {
    private GrassTrailGuard() {}

    public static final Guard guard = Guard.auto("grassTrailGuard");
    /** No map reaches this, and every int bound made from it is far from wrapping. */
    static final float LIMIT = 1e7f;
    private static final java.util.concurrent.atomic.AtomicLong dropped = new java.util.concurrent.atomic.AtomicLong();

    static boolean bad(float v) { return !(v >= -LIMIT && v <= LIMIT); }   // NaN fails both

    static boolean drop(boolean unsafe) {
        if (!unsafe || !guard.on) return false;
        if (dropped.getAndIncrement() == 0) Log.say("grassTrailGuard: skipped a grass stamp with an unusable position");
        return true;
    }

    public static boolean stamp(float a, float b, float c, float d, float e) {
        return drop(bad(a) || bad(b) || bad(c) || bad(d) || bad(e));
    }

    public static boolean track(float a, float b, float c, float d, float e, float f, float g) {
        return drop(bad(a) || bad(b) || bad(c) || bad(d) || bad(e) || bad(f) || bad(g));
    }

    @Patch(className = "grassiergrass.GrassTrails", methodName = "stamp", strictMatch = true)
    @Uses({"grassTrailGuard"})
    @On(Threads.Kind.ANY)
    public static class Stamp {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) float a, @Patch.Argument(1) float b, @Patch.Argument(2) float c,
                @Patch.Argument(3) float d, @Patch.Argument(4) float e) {
            try { return GrassTrailGuard.stamp(a, b, c, d, e); } catch (Throwable t) { GrassTrailGuard.guard.fail(t); return false; }
        }
    }

    @Patch(className = "grassiergrass.GrassTrails", methodName = "track", strictMatch = true)
    @Uses({"grassTrailGuard"})
    @On(Threads.Kind.ANY)
    public static class Track {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) float a, @Patch.Argument(1) float b, @Patch.Argument(2) float c,
                @Patch.Argument(3) float d, @Patch.Argument(4) float e, @Patch.Argument(5) float f, @Patch.Argument(6) float g) {
            try { return GrassTrailGuard.track(a, b, c, d, e, f, g); } catch (Throwable t) { GrassTrailGuard.guard.fail(t); return false; }
        }
    }
}

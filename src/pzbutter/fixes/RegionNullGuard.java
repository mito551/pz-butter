package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** regionNullGuard: while building areas are worked out again, a piece can belong to no region yet, and clearing its building then fails with a null error. There is nothing to clear, so it is skipped. */
@On(Threads.Kind.ANY)
public final class RegionNullGuard {
    private RegionNullGuard() {}

    public static final Guard guard = new Guard("regionNullGuard");

    @Guarded("guard")
    static void init() { guard.arm(); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean none(Object region) { return region == null; }

    /** The overload with a region; the other one takes only the list. */
    @Patch(className = "zombie.iso.areas.isoregion.data.DataChunk", methodName = "clearBuildingDefs", strictMatch = true)
    @Uses({"regionNullGuard"})
    public static class Clear {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object region, @Patch.Argument(1) Object cells, @Patch.Argument(2) Object done) { return none(region); }
    }
}

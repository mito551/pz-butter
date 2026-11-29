package shelf.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** Both bodies cannot throw: a field write, a clock read and a comparison. */
public final class Patches {
    private Patches() {}

    @Patch(className = "shelfcontents.Tracker", methodName = "check")
    public static class Check {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return CheckGate.skip(); }
    }

    /** scan ends by calling check to lay out what it found: that call must run. */
    @Patch(className = "shelfcontents.Tracker", methodName = "scan")
    public static class Scan {
        @Patch.OnEnter
        public static void enter() { CheckGate.mark(); }
    }
}

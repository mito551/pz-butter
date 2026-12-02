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

    /* P1: the flag that says Draw.draw is running; the drop itself is on ModelDraws.add. Both held with -Dpzbutter.shelf.cull. */
    @Patch(className = "shelfcontents.Draw", methodName = "draw")
    public static class DrawFlag {
        @Patch.OnEnter
        public static void enter() { CullGate.enter(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { CullGate.exit(); }
    }

    @Patch(className = "viewpoint.render.ModelDraws", methodName = "add")
    public static class DrawAdd {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(3) org.joml.Matrix4f m, @Patch.Local("slot") int slot) {
            slot = CullGate.drop(self, m);
            return slot >= 0;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("slot") int slot) {
            if (slot >= 0) ret = slot;
        }
    }
}

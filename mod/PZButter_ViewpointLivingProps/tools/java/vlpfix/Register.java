package vlpfix;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * C-118: ZombieBuddy registers a jar's @LuaMethod globals only for packages that have a @Patch class. This jar has none of its own, so
 * this advice on a method that runs once does nothing and gets the package registered.
 */
public final class Register {
    private Register() {}

    /** F8: Hooks.shouldKeep answers from a memo per (name, flags); only a miss reaches the target's regular expression. */
    @Patch(className = "viewpointlivingprops.Hooks", methodName = "shouldKeep")
    public static class ShouldKeep {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String name, @Patch.Argument(1) boolean a, @Patch.Argument(2) boolean b,
                                    @Patch.Argument(3) boolean c, @Patch.Local("hit") Boolean hit) {
            hit = Keep.get(name, a, b, c);
            return hit != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @Patch.Argument(1) boolean a, @Patch.Argument(2) boolean b,
                                @Patch.Argument(3) boolean c, @Patch.Return(readOnly = false) boolean ret, @Patch.Local("hit") Boolean hit) {
            if (hit != null) ret = hit;
            else Keep.put(name, a, b, c, ret);
        }
    }

    @Patch(className = "zombie.gameStates.MainScreenState", methodName = "enter")
    public static class Marker {
        @Patch.OnEnter
        public static void enter() { }
    }
}

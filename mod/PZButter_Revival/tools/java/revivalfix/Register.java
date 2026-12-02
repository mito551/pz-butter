package revivalfix;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * C-118: ZombieBuddy registers a jar's @LuaMethod globals only for packages that have a @Patch class. This jar has none of its own, so
 * this advice on a method that runs once does nothing and gets the package registered.
 */
public final class Register {
    private Register() {}

    @Patch(className = "zombie.gameStates.MainScreenState", methodName = "enter")
    public static class Marker {
        @Patch.OnEnter
        public static void enter() { }
    }
}

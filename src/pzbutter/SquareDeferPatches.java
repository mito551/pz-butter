package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * SquareDefer's hook on the event bus: the two Load events are the only ones that can be queued. The world events ride
 * on LuaPatches.TriggerEvent, which already holds an advice on the same method.
 */
@Uses({"squareDefer"})
@On(Threads.Kind.ANY)
public final class SquareDeferPatches {
    private SquareDeferPatches() {}

    @Guarded(value = "SquareDefer.guard", orElse = "false")
    public static boolean onEvent2(String event, Object arg) {
        return SquareDefer.onEvent(event, arg);
    }

    @Patch(className = "zombie.Lua.LuaEventManager", methodName = "triggerEvent", strictMatch = true)
    public static class Event2 {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String event, @Patch.Argument(1) Object arg) {
            return onEvent2(event, arg);
        }
    }
}

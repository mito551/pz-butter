package pzbutter;

/** C3 luaEventDispatchFast: the two pieces Event.trigger's handler loop asks of us (see LuaRewrites.eventFast). */
public final class LuaDispatch {
    private LuaDispatch() {}

    /** Stock built "Lua - " + name for every handler call and let GameProfiler.profile drop it; the label exists only while the profiler runs. */
    public static zombie.GameProfiler.ProfileArea area(zombie.GameProfiler gp, String name) {
        return zombie.GameProfiler.isRunning() ? gp.profile("Lua - " + name) : null;
    }

    /** list.contains(called) for the loop's "is the handler still registered": the slot it was called from answers first. */
    public static boolean present(java.util.ArrayList<?> cbs, Object called, int slot) {
        return slot < cbs.size() && cbs.get(slot) == called || cbs.contains(called);
    }
}

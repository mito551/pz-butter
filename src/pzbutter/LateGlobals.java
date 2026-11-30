package pzbutter;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import me.zed_0xff.zombie_buddy.Exposer;
import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * modopt-24 0.1. ZombieBuddy registers {@code @LuaMethod(global = true)} globals only after the game's exposeAll. A jar that
 * first appears in a save's mod list is added to the classpath later, so its patches apply but its globals are missing and
 * the Lua side falls back to stock. Before each Lua directory load, if any collected class has a global that is not in the
 * Lua environment, ask ZombieBuddy to expose again (its own public afterExposeAll).
 */
@Uses({"mod:PZButter_Boot.lateGlobals"})
@On(Threads.Kind.ANY)
public final class LateGlobals {
    private LateGlobals() {}

    /** The classes with at least one declared global that {@code has} does not know. */
    static List<String> missing(List<Class<?>> classes, Predicate<String> has) {
        List<String> out = new ArrayList<>();
        for (Class<?> c : classes) {
            for (Method m : c.getDeclaredMethods()) {
                LuaMethod a = m.getAnnotation(LuaMethod.class);
                if (a == null || !a.global()) continue;
                if (!has.test(a.name().isEmpty() ? m.getName() : a.name())) { out.add(c.getName()); break; }
            }
        }
        return out;
    }

    public static void expose() {
        try {
            var env = zombie.Lua.LuaManager.env;
            if (env == null || zombie.Lua.LuaManager.exposer == null) return;
            List<String> late = missing(Exposer.getClassesWithGlobalLuaMethod(), n -> env.rawget(n) != null);
            if (late.isEmpty()) return;
            Exposer.afterExposeAll();
            Log.say("late Lua globals exposed for " + String.join(", ", late));
        } catch (Throwable t) { Log.say("late Lua globals off (" + t + ")"); }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "LoadDirBase")
    public static class BeforeLuaDir {
        @Patch.OnEnter
        public static void enter() { LateGlobals.expose(); }
    }
}

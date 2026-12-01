package pzbutter;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import me.zed_0xff.zombie_buddy.Exposer;
import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * modopt-24 0.1. ZombieBuddy registers {@code @LuaMethod(global = true)} globals only after the game's exposeAll. A jar that
 * first appears in a save's mod list is added to the classpath later, so its patches apply but its globals are missing and
 * the Lua side falls back to stock. Before each Lua directory load, the globals of such a class from one of PZ Butter's own
 * jars are registered the way ZombieBuddy does it. Other authors' jars are left as ZombieBuddy leaves them (only named in
 * the log): switching on their code is not ours to do.
 */
@Uses({"mod:PZButter_Boot.lateGlobals"})
@On(Threads.Kind.ANY)
public final class LateGlobals {
    private LateGlobals() {}

    private static final Pattern OURS = Pattern.compile("[/\\\\]PZButter(_\\w+)?[/\\\\]");

    /** True for a jar path inside a mods/PZButter or mods/PZButter_<Target> folder. */
    static boolean ours(String jarPath) { return jarPath != null && OURS.matcher(jarPath).find(); }

    private static String jarOf(Class<?> c) {
        var source = c.getProtectionDomain().getCodeSource();
        return source == null || source.getLocation() == null ? null : source.getLocation().getPath();
    }

    /** The classes with at least one declared global that {@code has} does not know. */
    static List<Class<?>> missing(List<Class<?>> classes, Predicate<String> has) {
        List<Class<?>> out = new ArrayList<>();
        for (Class<?> c : classes) {
            for (Method m : c.getDeclaredMethods()) {
                LuaMethod a = m.getAnnotation(LuaMethod.class);
                if (a == null || !a.global()) continue;
                if (!has.test(a.name().isEmpty() ? m.getName() : a.name())) { out.add(c); break; }
            }
        }
        return out;
    }

    public static void expose() {
        try {
            var env = zombie.Lua.LuaManager.env;
            var exposer = zombie.Lua.LuaManager.exposer;
            if (env == null || exposer == null) return;
            for (Class<?> c : missing(Exposer.getClassesWithGlobalLuaMethod(), n -> env.rawget(n) != null)) {
                if (!ours(jarOf(c))) { Log.say("late Lua globals: left alone " + c.getName() + " (not a PZ Butter jar)"); continue; }
                try {
                    var make = c.getDeclaredConstructor();
                    make.setAccessible(true);
                    exposer.exposeGlobalFunctions(make.newInstance());
                    Log.say("late Lua globals exposed for " + c.getName());
                } catch (Throwable t) { Log.say("late Lua globals off for " + c.getName() + " (" + t + ")"); }
            }
        } catch (Throwable t) { Log.say("late Lua globals off (" + t + ")"); }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "LoadDirBase")
    public static class BeforeLuaDir {
        @Patch.OnEnter
        public static void enter() { LateGlobals.expose(); }
    }
}

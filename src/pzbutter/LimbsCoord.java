package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Project Real Limbs (mod RealLimbs): each of its hooks does nothing off the game thread, and it writes its physics pose
 * inside the bone update. A zombie it owns therefore runs as without PZ Butter: never on a frame worker, no skipped
 * update. The question is its own public {@code reallimbs.Hooks.ours(IsoZombie)}; game thread only.
 */
public final class LimbsCoord {
    private LimbsCoord() {}

    private static String hooks = "reallimbs.Hooks";
    private static volatile boolean looked;
    private static volatile MethodHandle ours;   // null once looked: Real Limbs is not installed

    static void use(String hooksClass) {
        hooks = hooksClass;
        ours = null;
        looked = false;
    }

    /** True: keep this zombie on the stock path. Also true when the question cannot be answered. */
    public static boolean owns(Object zombie) {
        try {
            if (!looked) find();
            MethodHandle h = ours;
            return h != null && (boolean) h.invokeExact(zombie);
        } catch (Throwable t) { return true; }
    }

    private static synchronized void find() {
        if (looked) return;
        try {
            // its advice is inlined into game classes, so the system loader sees it
            Class<?> c = Class.forName(hooks, false, ClassLoader.getSystemClassLoader());
            MethodHandle found = MethodHandles.dropArguments(MethodHandles.constant(boolean.class, true), 0, Object.class);
            String how = "no ownership query in this version, so every zombie stays on the stock path";
            for (Method m : c.getMethods())
                if (m.getName().equals("ours") && m.getParameterCount() == 1) {
                    found = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(boolean.class, Object.class));
                    how = "its zombies stay on the game thread and are never skipped";
                }
            ours = found;
            Log.say("realLimbs: " + how);
        } catch (ClassNotFoundException absent) {
            // not installed: nothing to keep off the workers
        } catch (Throwable t) {
            ours = MethodHandles.dropArguments(MethodHandles.constant(boolean.class, true), 0, Object.class);
            Log.say("realLimbs: cannot ask which zombies are its own (" + t + "), every zombie stays on the stock path");
        }
        looked = true;
    }
}

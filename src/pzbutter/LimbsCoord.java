package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Project Real Limbs (mod RealLimbs): each of its hooks does nothing off the game thread, and it writes its physics pose
 * inside the bone update. A zombie it owns therefore runs as without PZ Butter: never on a frame worker, no skipped
 * update. The question is its own public {@code reallimbs.Hooks.ours(IsoZombie)}; game thread only.
 * The crowd also walks through its falling and dead bodies ({@code Hooks.inert(IsoZombie)}). Its neighbours ask that on the
 * workers, where Real Limbs leaves the game's answer, so the game thread asks before them and the workers read what it said.
 */
public final class LimbsCoord {
    private LimbsCoord() {}

    private static String hooks = "reallimbs.Hooks";
    private static volatile boolean looked;
    private static volatile MethodHandle ours;   // null once looked: Real Limbs is not installed

    private static volatile MethodHandle inert;  // null: not installed, or a version without the question
    private static volatile Set<Object> through = Set.of();   // never changed once published
    static { WorldExit.join("entityUpdateParallel", () -> through = Set.of()).holds(() -> through.size()); }

    static void use(String hooksClass) {
        hooks = hooksClass;
        ours = inert = null;
        through = Set.of();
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

    /** {@link #owns} on the game thread, once per zombie before the workers run; also keeps for them whether the crowd walks through it. */
    public static boolean ownsNow(Object zombie) {
        boolean mine = owns(zombie);
        MethodHandle h = inert;
        Set<Object> t = through;
        if (h == null || !mine && t.isEmpty()) return mine;
        boolean in;
        try { in = mine && (boolean) h.invokeExact(zombie); } catch (Throwable e) { in = false; }
        if (in != t.contains(zombie)) {
            Set<Object> n = Collections.newSetFromMap(new IdentityHashMap<>());
            if (t.size() < 128) n.addAll(t);   // ponytail: zombies that left the world stay in until 128; the live ones are back within their next update
            if (in) n.add(zombie); else n.remove(zombie);
            through = n;
        }
        return mine;
    }

    /** Any thread: the crowd walks through this zombie, as of its last update on the game thread. */
    public static boolean walkedThrough(Object zombie) {
        Set<Object> t = through;
        return !t.isEmpty() && t.contains(zombie);
    }

    private static synchronized void find() {
        if (looked) return;
        try {
            // its advice is inlined into game classes, so the system loader sees it
            Class<?> c = Class.forName(hooks, false, ClassLoader.getSystemClassLoader());
            MethodHandle found = MethodHandles.dropArguments(MethodHandles.constant(boolean.class, true), 0, Object.class);
            String how = "no ownership query in this version, so every zombie stays on the stock path";
            for (Method m : c.getMethods())
                if (m.getName().equals("inert") && m.getParameterCount() == 1) {
                    inert = MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(boolean.class, Object.class));
                } else if (m.getName().equals("ours") && m.getParameterCount() == 1) {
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

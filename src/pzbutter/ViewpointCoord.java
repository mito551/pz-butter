package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Project Viewpoint (mod Viewpoint) keeps the 3D model of every zombie near the player, also of one the game's flat sight test calls
 * hidden: in first person it may be in plain view. It answers so only between the two calls its hook makes around
 * {@code IsoWorld.sceneCullZombies}. The horde scan asks the same questions at the start of the frame, so it makes the same two calls.
 * Game thread only.
 */
public final class ViewpointCoord {
    private ViewpointCoord() {}

    private static String hooks = "viewpoint.FixHooks";
    private static boolean looked;
    private static MethodHandle cull;   // null once looked: Viewpoint is not installed, or has no such call

    static void use(String hooksClass) {
        hooks = hooksClass;
        cull = null;
        looked = false;
    }

    /** True before the questions which zombies are seen, false after them. */
    public static void culling(boolean inside) {
        if (!looked) find();
        MethodHandle h = cull;
        if (h == null) return;
        try { h.invokeExact(inside); }
        catch (Throwable t) {
            cull = null;
            Log.say("viewpoint: its zombie cull call failed (" + t + "); zombies hidden from the flat view may lose their model");
        }
    }

    private static void find() {
        looked = true;
        try {
            // its advice is inlined into game classes, so the system loader sees it
            Class<?> c = Class.forName(hooks, false, ClassLoader.getSystemClassLoader());
            cull = MethodHandles.publicLookup().findStatic(c, "zombieCull", MethodType.methodType(void.class, boolean.class));
            Log.say("viewpoint: the horde scan asks which zombies are seen as Viewpoint's own cull does");
        } catch (ClassNotFoundException absent) {
            // not installed
        } catch (Throwable t) {
            Log.say("viewpoint: no zombie cull call in this version (" + t + "); zombies hidden from the flat view may lose their model");
        }
    }
}

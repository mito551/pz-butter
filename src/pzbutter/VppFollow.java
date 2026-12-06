package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** P2: the call vpp.Render.follow makes by reflection for every drawn body, through one MethodHandle. */
public final class VppFollow {
    public static final AddonGate gate = new AddonGate(VppGateConfig.CFG, "follow");
    private static MethodHandle handle;

    /** true: done, the original must not run. false: it runs unchanged. */
    public static boolean call(Object md, int n, Object key) {
        if (!gate.on) return false;
        if (handle == null) {
            try {
                Class<?> motion = AddonGate.cls("viewpoint.models.ModelMotion"), draws = AddonGate.cls("viewpoint.render.ModelDraws");
                handle = MethodHandles.privateLookupIn(motion, MethodHandles.lookup())
                    .findStatic(motion, "follow", MethodType.methodType(void.class, draws, int.class, Object.class, int.class))
                    .asType(MethodType.methodType(void.class, Object.class, int.class, Object.class, int.class));
            } catch (Throwable t) {
                gate.off(String.valueOf(t));
                return false;
            }
        }
        try {
            handle.invokeExact(md, n, key, 0);
            return true;
        } catch (Throwable t) {
            gate.fail(t);
            return false;
        }
    }

    private VppFollow() {}
}

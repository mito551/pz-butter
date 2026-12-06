package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * C1: `wt.immersive.SoftBody.uniforms(program, draws, index)` runs for every draw of Viewpoint's model pass (zombies and
 * players included). A draw with neither a structural snapshot nor a soft-body binding only writes the "off" uniforms
 * (zeros); when the previous call on this thread was such a draw on the same program, the call rewrites the same values
 * and is skipped. Proven at runtime: until `check` passes, those calls run and Viewpoint's uniform cache is compared
 * before and after (VhUniformState); one change switches C1 off. (Variant round 2026-11-26: this holder-class version beat
 * the lazily set handles by ~10 %.)
 */
public final class VhDrawGate {
    public static final AddonGate gate = new AddonGate(VhGateConfig.CFG, "drawGate");
    public static final AddonCheck check = new AddonCheck(gate, 2000);

    // ponytail: thread map is never pruned; only the render thread (and short-lived test threads) ever land here
    private static final Map<Thread, Object[]> LAST = new ConcurrentHashMap<>();

    /** The proof is re-run on one skippable call in this many: it runs and is compared, as before the proof. */
    public static final int RECHECK = 4096;
    private static int skippable;   // render thread; a lost count only moves the next re-check

    private VhDrawGate() {}

    public static boolean skipThis() { return ++skippable % RECHECK != 0; }

    /** Initialization-on-demand holder: the two target lookups resolve on first use from zero(). */
    private static final class H {
        static final MethodHandle SNAP;
        static final MethodHandle BIND;

        static {
            try {
                MethodType t = MethodType.methodType(Object.class, Object.class, int.class);
                MethodHandles.Lookup self = MethodHandles.lookup();
                Class<?> sr = AddonGate.cls("wt.immersive.StructuralRender");
                Class<?> sb = AddonGate.cls("wt.immersive.SoftBody");
                Method ms = sr.getDeclaredMethod("snapshot", Object.class, int.class);
                Method mb = sb.getDeclaredMethod("binding", Object.class, int.class);
                SNAP = MethodHandles.privateLookupIn(sr, self).unreflect(ms).asType(t);
                BIND = MethodHandles.privateLookupIn(sb, self).unreflect(mb).asType(t);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    /**
     * True when the target has no structural snapshot and no soft-body binding for this draw. Must use the target's own
     * lookups: `static synchronized StructuralRender$Snapshot wt.immersive.StructuralRender.snapshot(Object, int)` (public)
     * and `static synchronized SoftBody$Binding wt.immersive.SoftBody.binding(Object, int)` (package-private), resolved by
     * class name through AddonGate.cls (the target jar is not on the compile path).
     */
    public static boolean zero(Object draws, int index) throws Throwable {
        Object s = (Object) H.SNAP.invokeExact(draws, index);
        Object b = (Object) H.BIND.invokeExact(draws, index);
        return s == null && b == null;
    }

    /** This zero draw follows a zero draw recorded for the same program (identity) on this same thread. */
    public static boolean repeat(Object program, boolean zero) {
        Object[] last = LAST.get(Thread.currentThread());
        return zero && last != null && last[0] == program && (Boolean) last[1];
    }

    /** Called after every call that ran (not after skipped ones): remembers (thread, program, zero). */
    public static void record(Object program, boolean zero) {
        if (!zero) LAST.clear();   // a vehicle draw on any thread may have written the uniforms another thread's record vouches for
        LAST.put(Thread.currentThread(), new Object[] {program, zero});
    }
}

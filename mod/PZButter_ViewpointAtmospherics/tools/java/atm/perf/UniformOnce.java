package atm.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.IdentityHashMap;
import java.util.WeakHashMap;

/** P1: each per-bind uniform handler uploads once per program per frame (uniform values persist per GL program). Render thread only: no locking. */
public final class UniformOnce {
    private UniformOnce() {}

    public static final Gate gate = Gate.held("uniformOnce");

    public static final int FOLIAGE = 0, CLOUDS = 1, LIGHTING = 2, TREES = 3, COLOUR = 4;

    @SuppressWarnings("unchecked")
    private static final IdentityHashMap<Object, Boolean>[] done = new IdentityHashMap[5];
    private static final long[] frameOf = new long[5];
    static {
        for (int i = 0; i < done.length; i++) { done[i] = new IdentityHashMap<>(); frameOf[i] = Long.MIN_VALUE; }
    }

    private static final WeakHashMap<Object, Boolean> wetOf = new WeakHashMap<>();
    private static final MethodType HAS = MethodType.methodType(boolean.class, String.class);

    /** True if this (slot, program) was already handled in `frame`; otherwise records it. */
    public static boolean seen(int slot, Object program, long frame) {
        IdentityHashMap<Object, Boolean> m = done[slot];
        if (frameOf[slot] != frame) { m.clear(); frameOf[slot] = frame; }
        return m.put(program, Boolean.TRUE) != null;
    }

    /** program.has("uImmersiveWet"), once per program; true (never skip) when has() is not publicly reachable. */
    public static boolean wet(Object program) {
        Boolean w = wetOf.get(program);
        if (w == null) {
            try {
                MethodHandle has = MethodHandles.publicLookup().findVirtual(program.getClass(), "has", HAS);
                w = (boolean) has.invoke(program, "uImmersiveWet");
            } catch (Throwable t) {
                w = Boolean.TRUE;
            }
            wetOf.put(program, w);
        }
        return w;
    }

    /** The advice decision: wet programs keep SnowColour on every bind (it binds texture units). */
    public static boolean skip(int slot, Object program, long frame) {
        if (!gate.on || program == null) return false;
        if (slot == COLOUR && wet(program)) return false;
        return seen(slot, program, frame);
    }
}

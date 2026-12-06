package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.IdentityHashMap;

/** P1: each per-bind uniform handler uploads once per program per frame (uniform values persist per GL program). Render thread only: no locking. */
public final class AtmUniformOnce {
    private AtmUniformOnce() {}

    public static final AddonGate gate = AddonGate.held(AtmGateConfig.CFG, "uniformOnce");

    public static final int FOLIAGE = 0, CLOUDS = 1, LIGHTING = 2, TREES = 3, COLOUR = 4;

    @SuppressWarnings("unchecked")
    private static final IdentityHashMap<Object, Boolean>[] done = new IdentityHashMap[5];
    private static final long[] frameOf = new long[5];
    static {
        for (int i = 0; i < done.length; i++) { done[i] = new IdentityHashMap<>(); frameOf[i] = Long.MIN_VALUE; }
    }

    private static final MethodType HAS = MethodType.methodType(boolean.class, String.class);
    /** has(String) per program class; null when it is not publicly reachable (IrisProgram is package-private). */
    private static final ClassValue<MethodHandle> hasOf = new ClassValue<>() {
        @Override protected MethodHandle computeValue(Class<?> c) {
            try { return MethodHandles.publicLookup().findVirtual(c, "has", HAS); } catch (Throwable t) { return null; }
        }
    };

    private static IdentityHashMap<Object, Boolean> frame(int slot, long frame) {
        IdentityHashMap<Object, Boolean> m = done[slot];
        if (frameOf[slot] != frame) { m.clear(); frameOf[slot] = frame; }
        return m;
    }

    /** True if this (slot, program) was already handled in `frame`; otherwise records it. */
    public static boolean seen(int slot, Object program, long frame) {
        return frame(slot, frame).put(program, Boolean.TRUE) != null;
    }

    /** program.has("uImmersiveWet"); true (never skip) when has() is not publicly reachable or fails. */
    public static boolean wet(Object program) {
        MethodHandle has = hasOf.get(program.getClass());
        if (has == null) return true;
        try { return (boolean) has.invoke(program, "uImmersiveWet"); } catch (Throwable t) { return true; }
    }

    /**
     * The advice decision. Wet programs keep SnowColour on every bind (it binds texture units). The wet answer is asked again
     * at a program's first bind of each frame: GlProgram.relinkAll relinks the same objects in place, so a program can turn wet.
     */
    public static boolean skip(int slot, Object program, long frame) {
        if (!gate.on || program == null) return false;
        if (slot != COLOUR) return seen(slot, program, frame);
        IdentityHashMap<Object, Boolean> m = frame(COLOUR, frame);
        Boolean wet = m.get(program);
        if (wet == null) { m.put(program, wet(program)); return false; }
        return !wet;
    }
}

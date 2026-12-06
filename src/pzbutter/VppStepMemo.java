package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.IdentityHashMap;
import java.util.function.IntSupplier;

/** P4: vpp.Steps.heightAboveFloor's answer, reused while nothing in its inputs changed within one of the target's frames. */
public final class VppStepMemo {
    public static final AddonGate gate = new AddonGate(VppGateConfig.CFG, "stepMemo");
    public static final AddonCheck check = new AddonCheck(gate, 5000);
    /** The target's frame number; tests replace it. */
    public static IntSupplier frame = new IntSupplier() {
        private MethodHandle h;
        @Override public int getAsInt() {
            try {
                if (h == null) {
                    Class<?> engine = AddonGate.cls("vpp.Engine");
                    h = MethodHandles.privateLookupIn(engine, MethodHandles.lookup()).findStatic(engine, "frameNo", MethodType.methodType(int.class));
                }
                return (int) h.invokeExact();
            } catch (Throwable t) { throw new IllegalStateException("vpp.Engine.frameNo", t); }
        }
    };

    /** Per character: x, y, z, vanilla, result. Emptied when the frame changes. */
    private static final IdentityHashMap<Object, float[]> memo = new IdentityHashMap<>();
    private static int memoFrame;

    private static void roll() {
        int f = frame.getAsInt();
        if (f != memoFrame) { memo.clear(); memoFrame = f; }
    }

    // TODO: Variant rounds (V-014)
    public static Float get(Object c, float x, float y, float z, float vanilla) {
        roll();
        float[] e = memo.get(c);
        return e != null && e[0] == x && e[1] == y && e[2] == z && e[3] == vanilla ? e[4] : null;
    }

    public static void put(Object c, float x, float y, float z, float vanilla, float result) {
        roll();
        memo.put(c, new float[] {x, y, z, vanilla, result});
    }

    private VppStepMemo() {}
}

package ws.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.DoubleSupplier;

/**
 * Wind Sway's WindSway.shadowLayer(layers, index) invalidates the cascade layers 0 (every frame) and 1 (every third) while the wind is above 0.02, so the
 * sway shadows are redrawn. Held (-Dpzbutter.ws.shadowRate=true): the call is skipped for index 0 and 1 on all but every k-th frame, k from the wind strength
 * (1 in strong wind = stock; 2 in a moderate one; 4 in a breeze). The frame counter counts the calls with index 0. Layer 1's own every-third rule counts only the
 * calls that go through, so it stretches by the same k. The k table is a first guess to tune in the in-game side-by-side (storm vs breeze).
 */
public final class ShadowRate {
    private ShadowRate() {}

    public static final Gate gate = Gate.held("shadowRate");
    public static volatile DoubleSupplier strength = ShadowRate::liveStrength;

    private static long frame;
    private static MethodHandle getStrength;
    private static boolean resolved;

    public static boolean enabled() { return gate.on; }

    static int k(double s) { return s >= 0.7 ? 1 : s >= 0.35 ? 2 : 4; }

    /** True when the original shadowLayer must be skipped. */
    public static boolean skip(int index) {
        if (!gate.on || index < 0 || index > 1) return false;
        if (index == 0) frame++;
        return frame % k(strength.getAsDouble()) != 0;
    }

    static double liveStrength() {
        try {
            if (!resolved) {
                getStrength = MethodHandles.publicLookup().findStatic(Gate.cls("viewpointwind.WindSway"), "getStrength", MethodType.methodType(float.class));
                resolved = true;
            }
            return (float) getStrength.invokeExact();
        } catch (Throwable t) {
            gate.off("WindSway.getStrength is missing: " + t);
            return 1.0;
        }
    }

    public static void reset() { frame = 0; }
    public static void forceOn() { gate.on = true; }
}

package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.BooleanSupplier;

/**
 * Lazy cached {@link MethodHandle} probe for Viewpoint's {@code viewpoint.game.FixedTick} ({@code running()} and
 * {@code behind()}). Shared by {@link PhysicsStep} and {@link LuaBudget}; returns {@code false} when Viewpoint is not
 * installed or its shape differs. Never throws.
 */
final class VpTickProbe {
    private VpTickProbe() {}

    private static volatile boolean resolved;
    private static MethodHandle runningMh, behindMh;

    static BooleanSupplier runningTest, behindTest;

    private static void resolve() {
        if (resolved) return;
        resolved = true;
        try {
            ClassLoader cl = VpTickProbe.class.getClassLoader();
            Class<?> cls = Class.forName("viewpoint.game.FixedTick", false, cl);
            MethodHandles.Lookup lk = MethodHandles.publicLookup();
            runningMh = lk.findStatic(cls, "running", MethodType.methodType(boolean.class));
            behindMh = lk.findStatic(cls, "behind", MethodType.methodType(boolean.class));
        } catch (Throwable ignored) {
            runningMh = null;
            behindMh = null;
        }
    }

    /** True when Viewpoint's FixedTick loop is actively pacing the simulation. */
    static boolean isRunning() {
        BooleanSupplier test = runningTest;
        if (test != null) return test.getAsBoolean();
        if (!resolved) resolve();
        MethodHandle mh = runningMh;
        if (mh == null) return false;
        try { return (boolean) mh.invokeExact(); }
        catch (Throwable ignored) { runningMh = null; return false; }
    }

    /** True when Viewpoint's FixedTick is running a multi-tick catch-up step ({@code running && !paused && CLOCK.due()}). */
    static boolean isBehind() {
        BooleanSupplier test = behindTest;
        if (test != null) return test.getAsBoolean();
        if (!resolved) resolve();
        MethodHandle mh = behindMh;
        if (mh == null) return false;
        try { return (boolean) mh.invokeExact(); }
        catch (Throwable ignored) { behindMh = null; return false; }
    }

    static void resetForTest() {
        runningTest = null;
        behindTest = null;
    }
}

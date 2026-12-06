package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** GPU memory pressure: free below the tier floor, or new texture evictions. Source: viewpoint.platform.VideoMemory. */
public final class VpVram {
    private VpVram() {}

    static final int[] FLOORS = {450, 700, 950, 1200, 1500};            // MiB, by VRAM tier

    private static boolean was;                                         // pressure state of the last sample
    private static int lastEvictions = -1;
    private static MethodHandle freeMiB, evictions;

    public static int floorMib(int vramTier) { return FLOORS[Math.max(0, Math.min(4, vramTier))]; }

    /** Pure rule: under the floor now, still easing out above floor+300, or evictions just appeared. */
    public static boolean pressure(boolean was, int freeMib, int floorMib, int evictionsDelta) {
        return evictionsDelta > 0 || freeMib < floorMib || (was && freeMib < floorMib + 300);
    }

    /** Live sample; taken once per frame by consumers. Unavailable or failed lookups: tier 0 and no pressure. */
    public static boolean pressure(long nowMs) {
        try { bind(); }
        catch (Throwable t) { return false; }
        try {
            int free = (int) freeMiB.invokeExact();
            int evicted = (int) evictions.invokeExact();
            int delta = lastEvictions < 0 ? 0 : Math.max(0, evicted - lastEvictions);
            lastEvictions = evicted;
            was = pressure(was, free, floorMib(VpTiers.vram()), delta);
            return was;
        }
        catch (Throwable t) { return false; }
    }

    static void bind() throws ReflectiveOperationException {
        if (freeMiB != null) return;
        Class<?> vm = AddonGate.cls("viewpoint.platform.VideoMemory");
        MethodHandles.Lookup l = MethodHandles.privateLookupIn(vm, MethodHandles.lookup());
        freeMiB = l.findStatic(vm, "freeMiB", MethodType.methodType(int.class));
        evictions = l.findStatic(vm, "evictions", MethodType.methodType(int.class));
    }
}

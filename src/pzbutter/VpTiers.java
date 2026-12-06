package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Hardware tiers 0 (weakest) .. 4, taken once: RAM, VRAM, CPU hardware threads. Values above a threshold step up one tier. */
public final class VpTiers {
    private VpTiers() {}

    private static final int[] RAM = {10752, 14848, 23040, 36864};       // MiB: 10.5 / 14.5 / 22.5 / 36 GiB
    private static final int[] VRAM = {4710, 6758, 9830, 15155};        // MiB: 4.6 / 6.6 / 9.6 / 14.8 GiB
    private static final int[] CPUS = {6, 8, 12, 32};                   // hardware threads

    private static int ramT = -1, cpuT = -1, vramT = -1;

    public static int ram(long mib) { return tier(mib, RAM); }
    public static int vram(long mib) { return tier(mib, VRAM); }
    public static int cpu(int threads) { return tier(threads, CPUS); }

    private static int tier(long v, int[] thresholds) {
        int t = 0;
        while (t < thresholds.length && v >= thresholds[t]) t++;
        return t;
    }

    /** The value tier sets for itself, tier 0..4. */
    public static int pick(int tier, int... values) { return values[Math.max(0, Math.min(4, tier))]; }
    public static float pick(int tier, float... values) { return values[Math.max(0, Math.min(4, tier))]; }

    /** Installed RAM in MiB, tiered once. */
    public static int ram() {
        if (ramT < 0) {
            long b = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
            ramT = b > 0 ? ram(b >> 20) : 0;
        }
        return ramT;
    }

    public static int cpu() {
        if (cpuT < 0) cpuT = cpu(Runtime.getRuntime().availableProcessors());
        return cpuT;
    }

    /** Video memory in MiB: re-read until VideoMemory reports a total, then latch; a failed lookup stays tier 0. */
    public static int vram() {
        if (vramT >= 0) return vramT;
        try {
            Class<?> vm = AddonGate.cls("viewpoint.platform.VideoMemory");
            MethodHandle total = MethodHandles.privateLookupIn(vm, MethodHandles.lookup())
                    .findStatic(vm, "totalMiB", MethodType.methodType(int.class));
            long mib = (int) total.invokeExact();
            if (mib > 0) vramT = vram(mib);
        }
        catch (ClassNotFoundException | IllegalAccessException e) { vramT = 0; }
        catch (Throwable t) { /* read failed this once: retry next call */ }
        return Math.max(vramT, 0);
    }

    /** GPU tier = VRAM tier; an unknown VRAM (Intel, Arc) reads as tier 0 — refine from GL_RENDERER only if a tier-0 machine shows a loss. */
    public static int gpu() { return vram(); }
}

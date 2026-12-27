package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

/**
 * Hardware tiers 0 (weakest) .. 4, VRAM pressure, frame-feed snapshot, and reversible float-field swaps for Viewpoint units.
 */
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

    /** GPU tier = VRAM tier. */
    public static int gpu() { return vram(); }

    /** GPU memory pressure: free below the tier floor, or new texture evictions. Source: viewpoint.platform.VideoMemory. */
    public static final class Vram {
        private Vram() {}

        static final int[] FLOORS = {450, 700, 950, 1200, 1500};
        private static boolean was;
        private static int lastEvictions = -1;
        private static MethodHandle freeMiB, evictions;

        public static int floorMib(int vramTier) { return FLOORS[Math.max(0, Math.min(4, vramTier))]; }

        public static boolean pressure(boolean was, int freeMib, int floorMib, int evictionsDelta) {
            return evictionsDelta > 0 || freeMib < floorMib || (was && freeMib < floorMib + 300);
        }

        public static boolean pressure(long nowMs) {
            try { bind(); }
            catch (Throwable t) { return false; }
            try {
                int free = (int) freeMiB.invokeExact();
                int evicted = (int) evictions.invokeExact();
                int delta = lastEvictions < 0 ? 0 : Math.max(0, evicted - lastEvictions);
                lastEvictions = evicted;
                was = pressure(was, free, floorMib(vram()), delta);
                return was;
            } catch (Throwable t) { return false; }
        }

        static void bind() throws ReflectiveOperationException {
            if (freeMiB != null) return;
            Class<?> vm = AddonGate.cls("viewpoint.platform.VideoMemory");
            MethodHandles.Lookup l = MethodHandles.privateLookupIn(vm, MethodHandles.lookup());
            freeMiB = l.findStatic(vm, "freeMiB", MethodType.methodType(int.class));
            evictions = l.findStatic(vm, "evictions", MethodType.methodType(int.class));
        }
    }

    /** One float field overridden for a while and restored bit for bit, so Viewpoint's own save still sees the player's value. */
    public static final class Swap {
        private static final List<Swap> ALL = new ArrayList<>();

        private final VarHandle field;
        private final Object owner;
        private float saved;
        private boolean active;
        private boolean registered;

        public Swap(VarHandle field, Object owner) {
            this.field = field;
            this.owner = owner;
        }

        private void registerOnce() {
            if (!registered) {
                registered = true;
                synchronized (ALL) { ALL.add(this); }
            }
        }

        public void write(float v) {
            if (!active) {
                try { saved = (float) field.get(owner); }
                catch (Throwable t) { return; }
                active = true;
                registerOnce();
            }
            field.set(owner, v);
        }

        /** Raises the field to {@code v} only if its current value is smaller, reading the field once. Returns true if active. */
        public boolean writeIfLess(float v) {
            if (!active) {
                float cur;
                try { cur = (float) field.get(owner); }
                catch (Throwable t) { return false; }
                if (cur >= v) return false;
                saved = cur;
                active = true;
                registerOnce();
            }
            field.set(owner, v);
            return true;
        }

        public void restore() {
            if (!active) return;
            active = false;
            try { field.set(owner, saved); } catch (Throwable ignored) { }
        }

        public boolean active() { return active; }

        public static void restoreAll() {
            synchronized (ALL) {
                for (int i = ALL.size() - 1; i >= 0; i--) {
                    Swap s = ALL.get(i);
                    if (s.active) s.restore();
                }
            }
        }
    }

    /** One snapshot of {@link FrameFeed}'s last window for the Viewpoint units. */
    public static final class Feed {
        public static final int BALANCED = 0, GPU = 1, MAIN = 2, RCPU = 3;

        public record Window(long atMs, double budgetMs, double p50Ms, double p90Ms, double p99Ms, double maxMs,
                             double mainMs, double gpuMs, double renderMs, int bound) {}

        private static volatile Window lastWindow;

        private Feed() {}

        public static Window window() {
            long at = FrameFeed.windowAtMs;
            if (at == 0) return null;
            Window w = lastWindow;
            if (w != null && w.atMs() == at) return w;
            w = new Window(at, FrameFeed.budgetMs, FrameFeed.p50Ms, FrameFeed.p90Ms, FrameFeed.p99Ms, FrameFeed.maxMs,
                FrameFeed.mainMs, FrameFeed.gpuMs, FrameFeed.renderMs, FrameFeed.bound);
            lastWindow = w;
            return w;
        }

        public static long lastHitchMs() { return FrameFeed.lastHitchMs; }

        public static boolean stutter(Window w, long lastHitchMs, long nowMs) {
            if (w.maxMs() > 20) return true;
            if (lastHitchMs > 0 && nowMs - lastHitchMs <= 2500) return true;
            return w.budgetMs() > 0 && w.p99Ms() > 1.35 * w.budgetMs();
        }
    }
}

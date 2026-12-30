package pzbutter;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;

/**
 * softHeapAdaptive and gcForced, ported in behaviour from PZViewpointOptimizer (docs/specs/PZViewpointOptimizer.md B4).
 * The decisions are pure; once a second the game thread samples the heap, and a forced collection runs on its own thread.
 * Sizes are MB.
 */
public final class MemoryCare {
    private MemoryCare() {}

    static final Guard softGuard = new Guard("softHeapAdaptive");
    static final Guard gcGuard = new Guard("gcForced");
    static final Guard giveBackGuard = new Guard("heapGiveBack");
    static { FrameEnd.join(softGuard, now -> onFrame(), gcGuard, NativeTrim.guard, giveBackGuard); }

    /** The add-on's Viewpoint pool total (PoolCaps.poolBytes); sampled once a second, the drop since the last sample feeds gcDue. */
    public static volatile java.util.function.LongSupplier viewpointPoolBytes;

    enum Phase { BOOT, LOADED, STEADY }

    // by RAM tier 0..4
    private static final long[] BOOT = {2048, 2560, 3072, 4096, 5120}, HEADROOM = {512, 640, 768, 1024, 1280},
        FLOOR = {2048, 2560, 3072, 3584, 4096}, CEIL = {3584, 4608, 6144, 8192, 10240},
        COMMITTED = {2048, 2600, 3400, 4600, 6144}, GROWTH = {768, 1024, 1536, 2304, 3072}, PHYS_FLOOR = {1500, 2200, 3000, 4000, 5500};

    static final long LOAD_WINDOW_MS = 15_000, WORLD_GC_DELAY_MS = 3_000, MIN_COOLDOWN_MS = 25_000, MAX_COOLDOWN_MS = 120_000,
        USELESS_COOLDOWN_MS = 600_000, MAX_DEFER_MS = 15_000;

    static int tier(long ramMb) {
        return ramMb > 36_864 ? 4 : ramMb > 22_500 ? 3 : ramMb > 14_500 ? 2 : ramMb > 10_500 ? 1 : 0;
    }

    /**
     * The soft limit wanted now. applied 0: none set yet. A change under 256 MB is not made, and during a stutter the
     * limit is not lowered unless the machine is short of physical memory.
     */
    static long softTargetMb(Phase phase, int tier, long liveMb, long maxMb, boolean stutter, boolean lowPhys, long applied) {
        long cap = Math.max(1024, maxMb - 256);
        long want;
        if (phase == Phase.BOOT) want = Math.min(BOOT[tier], cap);
        else if (phase == Phase.LOADED) want = Math.min(BOOT[tier] + 1024, cap);
        else {
            long low = Math.min(FLOOR[tier], cap), high = Math.max(low, Math.min(CEIL[tier], cap));
            want = Math.max(low, Math.min(high, Math.round(Math.max(256, liveMb) * 1.45) + HEADROOM[tier]));
        }
        if (stutter && !lowPhys && applied > 0 && want < applied) return applied;
        return applied > 0 && Math.abs(want - applied) < 256 ? applied : want;
    }

    /** The watchdog's memory between seconds. */
    static final class Watch {
        long baseMb, lastGcMs, firstWantedMs, cooldownMs = MIN_COOLDOWN_MS;
        int useless;
    }

    /**
     * True when a forced collection is due. Pressure: a large committed heap that is at least 1024 MB unused, or that grew
     * well past what the last collection left; or little free physical memory with something to give back. During a
     * stutter it waits up to 15 s, unless physical memory is short.
     */
    static boolean gcDue(Watch w, int tier, long usedMb, long committedMb, long freePhysMb, boolean stutter, long nowMs) {
        return gcDue(w, tier, usedMb, committedMb, freePhysMb, stutter, nowMs, 0);
    }

    /** poolShrinkMb: how much the Viewpoint pools lost since the last sample; 64+ MiB wants a collection on its own. */
    static boolean gcDue(Watch w, int tier, long usedMb, long committedMb, long freePhysMb, boolean stutter, long nowMs, long poolShrinkMb) {
        if (w.baseMb == 0 || usedMb < w.baseMb) w.baseMb = Math.max(256, usedMb);
        long unused = Math.max(0, committedMb - usedMb), grown = Math.max(0, usedMb - w.baseMb);
        boolean big = (committedMb >= COMMITTED[tier] && (unused >= 1024 || grown >= GROWTH[tier])) || poolShrinkMb >= 64;
        boolean lowPhys = freePhysMb > 0 && freePhysMb < PHYS_FLOOR[tier] && (unused >= 512 || grown >= 1024);
        if (w.lastGcMs != 0 && nowMs - w.lastGcMs < w.cooldownMs) return false;
        if (!big && !lowPhys) { w.firstWantedMs = 0; return false; }
        if (w.firstWantedMs == 0) w.firstWantedMs = nowMs;
        if (stutter && !lowPhys && nowMs - w.firstWantedMs < MAX_DEFER_MS) return false;
        w.lastGcMs = nowMs;
        w.firstWantedMs = 0;
        return true;
    }

    /** After a watchdog collection: the wait before the next grows while collections give little back. */
    static void gcDone(Watch w, long committedBefore, long committedAfter, long usedAfter) {
        w.baseMb = Math.max(256, usedAfter);
        long freed = committedBefore - committedAfter;
        w.useless = freed >= 256 ? 0 : freed < 128 ? w.useless + 1 : w.useless;
        w.cooldownMs = freed >= 512 ? MIN_COOLDOWN_MS : w.useless >= 2 ? USELESS_COOLDOWN_MS : Math.min(MAX_COOLDOWN_MS, w.cooldownMs * 2);
    }

    // ---- the game side ----

    private static final Watch watch = new Watch();
    private static long nextMs, worldMs, applied;
    private static boolean menuDone, worldGcDue;
    private static int ramTier = -1;
    private static volatile boolean collecting;

    static void init() {
        softGuard.on = softGuard.arm();
        gcGuard.on = gcGuard.arm();
        giveBackGuard.on = giveBackGuard.arm();
    }

    public static void onWorldStart() {
        if (NativeTrim.guard.on) NativeTrim.worldStart(System.nanoTime() / 1_000_000);
        if (!softGuard.on && !gcGuard.on) return;
        worldMs = System.nanoTime() / 1_000_000;
        worldGcDue = gcGuard.on;
    }

    public static void onWorldExit() {
        NativeTrim.worldExit();
        if (!softGuard.on && !gcGuard.on) return;
        worldMs = 0;
        worldGcDue = false;
        menuDone = false;
    }

    public static void onFrame() {
        if (!softGuard.on && !gcGuard.on && !NativeTrim.guard.on && !giveBackGuard.on) return;
        long now = System.nanoTime() / 1_000_000;
        if (now < nextMs) return;
        nextMs = now + 1000;
        NativeTrim.poll(now);
        if (giveBackGuard.on && !gaveBack) try { gaveBack = true; giveBack(); } catch (Throwable t) { giveBackGuard.fail(t); }
        if (!softGuard.on && !gcGuard.on) return;
        MemoryUsage heap;
        long freePhys = -1;
        try {
            heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            if (ramTier < 0) {
                long ram = 16_384;
                if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) ram = os.getTotalMemorySize() >> 20;
                ramTier = tier(ram);
            }
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) freePhys = os.getFreeMemorySize() >> 20;
        } catch (Throwable t) { softGuard.fail(t); gcGuard.fail(t); return; }
        FrameWindow.Stats fs = FrameWindow.last(120);
        boolean stutter = fs.frames() > 0 && fs.p99Ms() > 50;
        if (softGuard.on) try { soft(heap, freePhys, stutter, now); } catch (Throwable t) { softGuard.on = false; Log.say("softHeapAdaptive off: " + t); }
        if (gcGuard.on) try { gc(heap, freePhys, stutter, now); } catch (Throwable t) { gcGuard.fail(t); }
    }

    private static boolean gaveBack;

    static boolean giveBackWanted(long ramMb, boolean g1, boolean playersOwn) {
        return g1 && !playersOwn && tier(ramMb) <= 2;
    }

    /**
     * heapGiveBack: G1 returns nothing to the system until 70 % of its heap is empty. After loading a long mod list the game then holds 6 GB for 3 GB
     * in use, and a PC with 16 GB swaps while it loads. With 30 % the rest goes back after Java's own background clean-ups. Both switches may be changed while Java runs.
     */
    static String giveBack() {
        var hs = ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
        var dflt = com.sun.management.VMOption.Origin.DEFAULT;
        boolean own = hs.getVMOption("MaxHeapFreeRatio").getOrigin() != dflt || hs.getVMOption("MinHeapFreeRatio").getOrigin() != dflt;
        long ram = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os ? os.getTotalMemorySize() >> 20 : 0;
        boolean g1 = Boolean.parseBoolean(hs.getVMOption("UseG1GC").getValue());
        if (!giveBackWanted(ram, g1, own)) return said("heapGiveBack: left alone (" + ram + " MB of memory, G1 " + g1 + ", set by the player " + own + ")");
        hs.setVMOption("MinHeapFreeRatio", "10");
        hs.setVMOption("MaxHeapFreeRatio", "30");
        return said("heapGiveBack: Java returns memory once 30 % of its heap is empty, not 70 % (" + ram + " MB of memory)");
    }

    private static String said(String line) {
        Log.say(line);
        return line;
    }

    /** SoftMaxHeapSize is read by ZGC and Shenandoah only; G1 (what Viewpoint's memory window asks for, C-304) ignores it. */
    static boolean softHeapSupported(java.util.List<String> collectorNames) {
        for (String n : collectorNames) if (n.startsWith("ZGC") || n.startsWith("Shenandoah")) return true;
        return false;
    }

    private static void soft(MemoryUsage heap, long freePhys, boolean stutter, long now) {
        long max = heap.getMax() >> 20;
        if (max <= 0) return;
        if (applied == 0) {   // C-341: on G1 the limit does nothing, so none is set and the log does not claim one
            var names = new java.util.ArrayList<String>();
            for (var b : ManagementFactory.getGarbageCollectorMXBeans()) names.add(b.getName());
            if (!softHeapSupported(names)) {
                softGuard.on = false;
                Log.say("softHeapAdaptive: off, the collector is " + String.join(", ", names) + " and only ZGC or Shenandoah read the soft heap limit");
                return;
            }
        }
        Phase phase = worldMs == 0 ? Phase.BOOT : now - worldMs < LOAD_WINDOW_MS ? Phase.LOADED : Phase.STEADY;
        long live = liveMb();
        long want = softTargetMb(phase, ramTier, live > 0 ? live : heap.getUsed() >> 20, max, stutter,
            freePhys > 0 && freePhys < PHYS_FLOOR[ramTier], applied);
        if (want == applied) return;
        ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).setVMOption("SoftMaxHeapSize", Long.toString(want << 20));
        Log.say("softHeapAdaptive: soft heap limit " + want + " MB (" + phase + ", " + (applied == 0 ? "first" : "was " + applied + " MB") + ")");
        applied = want;
    }

    /** What the last collection of each heap pool left in use; 0 before one ran. */
    private static long liveMb() {
        long sum = 0;
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
            if (p.getType() != MemoryType.HEAP) continue;
            MemoryUsage u = p.getCollectionUsage();
            if (u != null) sum += u.getUsed();
        }
        return sum >> 20;
    }

    private static long lastPoolBytes;

    private static void gc(MemoryUsage heap, long freePhys, boolean stutter, long now) {
        if (collecting) return;
        if (!menuDone && worldMs == 0) { menuDone = true; collect("main menu", false); return; }
        if (worldGcDue && now - worldMs >= WORLD_GC_DELAY_MS) { worldGcDue = false; collect("world loaded", false); return; }
        long shrink = 0;
        java.util.function.LongSupplier sup = viewpointPoolBytes;
        if (sup != null) try {
            long b = sup.getAsLong();
            if (lastPoolBytes > 0 && b < lastPoolBytes) shrink = (lastPoolBytes - b) >> 20;
            lastPoolBytes = b;
        } catch (Throwable ignored) { }
        // C-282: no watchdog collection once a world runs: a stop-the-world full GC of 0.4-2.8 s mid-play freed nothing (committed unchanged)
        if (worldMs != 0) return;
        if (gcDue(watch, ramTier, heap.getUsed() >> 20, heap.getCommitted() >> 20, freePhys, stutter, now, shrink)) collect("memory pressure", true);
    }

    /** Menu and world-load cleanups collect twice, 300 ms apart; the watchdog once. */
    private static void collect(String why, boolean watchdog) {
        collecting = true;
        Thread t = Threads.daemon(() -> {
            try {
                var mem = ManagementFactory.getMemoryMXBean();
                long before = mem.getHeapMemoryUsage().getCommitted() >> 20, start = System.nanoTime();
                System.gc();
                if (!watchdog) { Thread.sleep(300); System.gc(); }
                Thread.sleep(300);
                MemoryUsage after = mem.getHeapMemoryUsage();
                if (watchdog) gcDone(watch, before, after.getCommitted() >> 20, after.getUsed() >> 20);
                Log.say("gcForced (" + why + "): committed " + before + " -> " + (after.getCommitted() >> 20) + " MB in " + (System.nanoTime() - start) / 1_000_000 + " ms");
            } catch (Throwable e) { gcGuard.fail(e); }
            finally { collecting = false; }
        }, "PZ Butter forced GC");
        t.start();
    }
}

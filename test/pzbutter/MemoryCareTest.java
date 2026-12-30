package pzbutter;

import pzbutter.MemoryCare.Phase;

/** softHeapAdaptive and gcForced decisions (docs/specs/PZViewpointOptimizer.md B4), and the U2/U3 pure rules. */
final class MemoryCareTest {
    static void run() {
        check(MemoryCare.tier(8192) == 0 && MemoryCare.tier(16384) == 2 && MemoryCare.tier(32768) == 3 && MemoryCare.tier(65536) == 4, "RAM tiers");
        check(MemoryCare.softHeapSupported(java.util.List.of("ZGC Cycles", "ZGC Pauses")), "ZGC reads the soft limit");
        check(MemoryCare.softHeapSupported(java.util.List.of("ZGC Minor Cycles", "ZGC Major Pauses")), "generational ZGC too");
        check(MemoryCare.softHeapSupported(java.util.List.of("Shenandoah Pauses", "Shenandoah Cycles")), "Shenandoah too");
        check(!MemoryCare.softHeapSupported(java.util.List.of("G1 Young Generation", "G1 Concurrent GC", "G1 Old Generation")), "G1 ignores it");
        check(MemoryCare.softTargetMb(Phase.BOOT, 2, 0, 16384, false, false, 0) == 3072, "boot limit");
        check(MemoryCare.softTargetMb(Phase.LOADED, 2, 0, 16384, false, false, 3072) == 4096, "load raises it");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 3000, 16384, false, false, 0) == 5118, "steady: live x 1.45 + headroom");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 100, 16384, false, false, 0) == 3072, "steady floor");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 9000, 16384, false, false, 0) == 6144, "steady ceiling");
        check(MemoryCare.softTargetMb(Phase.BOOT, 4, 0, 3000, false, false, 0) == 2744, "never above max heap - 256");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 100, 16384, true, false, 6000) == 6000, "no lowering during a stutter");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 100, 16384, true, true, 6000) == 3072, "unless memory is short");
        check(MemoryCare.softTargetMb(Phase.STEADY, 2, 100, 16384, false, false, 3200) == 3200, "changes under 256 MB are skipped");

        // heapGiveBack: only G1, only up to about 22 GB, never over the player's own switches; then the real switches of this Java
        check(MemoryCare.giveBackWanted(15_883, true, false), "a 16 GB PC with G1");
        check(!MemoryCare.giveBackWanted(32_000, true, false) && !MemoryCare.giveBackWanted(15_883, false, false) && !MemoryCare.giveBackWanted(15_883, true, true), "not with 32 GB, another collector or the player's own switch");
        var hs = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
        String said = MemoryCare.giveBack(), ratio = hs.getVMOption("MaxHeapFreeRatio").getValue();
        check(said.contains("left alone") ? !ratio.equals("30") : ratio.equals("30") && hs.getVMOption("MinHeapFreeRatio").getValue().equals("10"), "the switches follow the log line: " + said + " / " + ratio);

        MemoryCare.Watch w = new MemoryCare.Watch();
        check(!MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 1_000), "a small heap is left alone");
        check(MemoryCare.gcDue(w, 2, 2000, 4000, 8000, false, 2_000), "much unused committed heap");
        check(!MemoryCare.gcDue(w, 2, 2000, 4000, 8000, false, 3_000), "cooldown");
        MemoryCare.gcDone(w, 4000, 3950, 2000);
        check(w.cooldownMs == 50_000 && w.useless == 1, "a useless collection doubles the wait");
        MemoryCare.gcDone(w, 4000, 3950, 2000);
        check(w.cooldownMs == MemoryCare.USELESS_COOLDOWN_MS, "two in a row: ten minutes");
        MemoryCare.gcDone(w, 4000, 3000, 2000);
        check(w.cooldownMs == MemoryCare.MIN_COOLDOWN_MS && w.useless == 0, "a useful one resets");
        w = new MemoryCare.Watch();
        check(!MemoryCare.gcDue(w, 2, 2000, 4000, 8000, true, 1_000), "waits through a stutter");
        check(!MemoryCare.gcDue(w, 2, 2000, 4000, 8000, true, 15_000), "up to 15 s");
        check(MemoryCare.gcDue(w, 2, 2000, 4000, 8000, true, 16_000), "then runs");
        check(MemoryCare.gcDue(new MemoryCare.Watch(), 2, 2000, 2600, 1000, true, 1), "short physical memory does not wait");

        // the Viewpoint pool-shrink trigger: no committed-heap gate, same cooldowns
        w = new MemoryCare.Watch();
        check(MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 1_000, 64), "a shrunken Viewpoint pool is enough");
        check(!MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 2_000, 64), "cooldown still applies");
        w = new MemoryCare.Watch();
        check(!MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 1_000, 63), "63 MB is not enough");
        check(!MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 26_000, 63), "63 MB is not enough later either");
        check(MemoryCare.gcDue(w, 2, 2000, 2500, 8000, false, 27_000, 64), "64 MB is, with no cooldown running");

        // U2 cadence tiers
        check(AnimSkip.distantCadence(50 * 50, 50, 4, 0, 8, false) == 0, "exactly the distance is not distant");
        check(AnimSkip.distantCadence(51 * 51, 50, 4, 0, 8, false) == 4, "one tier");
        check(AnimSkip.distantCadence(71 * 71, 50, 4, 70, 8, false) == 8, "far tier");
        check(AnimSkip.distantCadence(60 * 60, 50, 4, 70, 8, false) == 4, "between the tiers");
        check(AnimSkip.distantCadence(45 * 45, 50, 4, 0, 8, true) == 6, "under load: closer and half again slower");
        check(AnimSkip.distantCadence(65 * 65, 50, 4, 70, 8, true) == 12, "under load, far tier");
        check(AnimSkip.distantCadence(19 * 19, 20, 4, 0, 8, true) == 6, "load never goes below 18 tiles");
        check(AnimSkip.distantCadence(11 * 11, 10, 4, 0, 8, true) == 6 && AnimSkip.distantCadence(9 * 9, 10, 4, 0, 8, true) == 0, "a shorter set distance is kept");

        // U3 verified steps
        check(Governor.improved(20, 40, 19, 40) && Governor.improved(20, 40, 20, 36) && !Governor.improved(20, 40, 19.5, 38), "what counts as a gain");
        Governor.State s = new Governor.State();
        s.verify = true;
        Governor.step(s, 30, 40, 16.7, 1_000);
        check(Governor.step(s, 30, 40, 16.7, 2_000) == 1, "two slow seconds step down");
        check(Governor.step(s, 30, 40, 16.7, 9_000) == 1, "nothing more until the window is all new frames (300 x 30 ms)");
        check(Governor.step(s, 30, 40, 16.7, 11_000) == 0, "no gain: undone");
        for (long t = 15_000; t < 41_000; t += 1_000) check(Governor.step(s, 30, 40, 16.7, t) == 0, "parked for 30 s");
        Governor.step(s, 30, 40, 16.7, 42_000);
        check(Governor.step(s, 30, 40, 16.7, 43_000) == 1, "tries again after the park");
        check(Governor.step(s, 24, 40, 16.7, 53_000) >= 1 && s.verifyFrom != 0, "a gain is kept");
        Governor.State off = new Governor.State();
        Governor.step(off, 30, 40, 16.7, 1_000);
        Governor.step(off, 30, 40, 16.7, 2_000);
        check(off.verifyFrom == -1, "without the key nothing is verified");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayDeque;
import java.util.concurrent.ThreadPoolExecutor;

import static java.lang.invoke.MethodHandles.privateLookupIn;
import static java.lang.invoke.MethodType.methodType;

/** G4: model pack loading. Wider worker pool, pumped in-flight queue, upload budget, pool ceiling. Held: -Dpzbutter.vp.packLoading=true. Thread: game (pump), render (upload meter). */
public final class VpPackPump {
    private VpPackPump() {}
    public static final AddonGate gate = Addons.vpGap("packLoading");

    static final long WANTED_MS = 5000;
    private static final int[] WORKERS = {2, 3, 4, 6, 8};
    private static final int[] CAPS = {12, 16, 24, 32, 48};
    private static final double[] FACTOR = {0.8, 0.9, 1.0, 1.12, 1.25};
    private static final long[] CEILINGS = {192, 320, 512, 768, 1024};

    // pure rules
    static int workers(int cpuTier) { return WORKERS[VpPoolCaps.tier(cpuTier)]; }

    static int inFlightCap(int cpuTier, boolean throttled) { return throttled ? 8 : CAPS[VpPoolCaps.tier(cpuTier)]; }

    static double uploadMs(double targetFps, int cpuTier, boolean stutter) {
        if (stutter) return 0.5;
        double ms = targetFps >= 110 ? 0.8 : targetFps >= 75 ? 1.2 : targetFps >= 55 ? 1.6 : 2.2;
        return ms * FACTOR[VpPoolCaps.tier(cpuTier)];
    }

    static long uploadBytes(double targetFps, boolean stutter) {
        if (stutter) return 1L << 20;
        return targetFps >= 110 ? 1L << 20 : targetFps >= 75 ? 3L << 19 : targetFps >= 55 ? 2L << 20 : 3L << 20;
    }

    static long ceilingMib(int vramTier) { return CEILINGS[VpPoolCaps.tier(vramTier)]; }

    // bound members
    private static boolean bound;
    private static MethodHandle read, failed, wanted, art, onWay, itsWay, offWay, dropped, full, poolCap, poolUsed;
    private static java.lang.invoke.VarHandle workerVH, askedVH, packsVH;
    private static boolean resized;

    public static synchronized void bind() throws ReflectiveOperationException {
        if (bound) return;
        Class<?> loads = AddonGate.cls("viewpoint.packs.PackLoads");
        Class<?> model = AddonGate.cls("viewpoint.render.PackModel");
        Class<?> models = AddonGate.cls("viewpoint.render.PackModels");
        Class<?> data = AddonGate.cls("viewpoint.render.PackData");
        Class<?> pool = AddonGate.cls("viewpoint.platform.Pool");
        MethodHandles.Lookup pub = MethodHandles.publicLookup();
        MethodHandles.Lookup lp = privateLookupIn(loads, MethodHandles.lookup());
        MethodHandles.Lookup mp = privateLookupIn(models, MethodHandles.lookup());
        workerVH = lp.findStaticVarHandle(loads, "WORKER", ThreadPoolExecutor.class);
        askedVH = lp.findStaticVarHandle(loads, "asked", ArrayDeque.class);
        read = lp.findStatic(loads, "read", methodType(void.class, model)).asType(methodType(void.class, Object.class));
        failed = pub.findVirtual(model, "failed", methodType(void.class));
        wanted = pub.findVirtual(model, "wanted", methodType(long.class));
        art = pub.findVirtual(data, "art", methodType(String.class));
        onWay = pub.findStatic(models, "onTheirWay", methodType(int.class));
        itsWay = pub.findStatic(models, "onItsWay", methodType(void.class));
        offWay = pub.findStatic(models, "offItsWay", methodType(void.class));
        dropped = pub.findStatic(models, "dropped", methodType(void.class, model));
        full = pub.findStatic(models, "full", methodType(boolean.class));
        packsVH = pub.findStaticVarHandle(pool, "PACKS", pool);
        poolCap = pub.findVirtual(pool, "cap", methodType(long.class)).asType(methodType(long.class, Object.class));
        poolUsed = pub.findVirtual(pool, "used", methodType(long.class)).asType(methodType(long.class, Object.class));
        bound = true;
    }

    private static void ensureBound() throws ReflectiveOperationException {
        if (!bound) bind();
    }

    /** PackLoads.frame() exit: pump waiting requests into the (resized) worker pool. Game thread. */
    public static void onFrame() {
        if (!gate.on) return;
        try {
            ensureBound();
            if (!resized) {
                ThreadPoolExecutor w = (ThreadPoolExecutor) workerVH.get();
                int n = workers(VpTiers.cpu());
                w.setMaximumPoolSize(n); // raising: max before core
                w.setCorePoolSize(n);
                resized = true;
            }
            int cap = inFlightCap(VpTiers.cpu(), VpLadders.throttle() > 0);
            Object packs = packsVH.get();
            long free = (long) poolCap.invokeExact(packs) - (long) poolUsed.invokeExact(packs);
            ArrayDeque<?> asked = (ArrayDeque<?>) askedVH.get();
            long now = System.nanoTime();
            while ((int) onWay.invokeExact() < cap && !(boolean) full.invokeExact() && free >= (1L << 20)) {
                Object m = asked.poll();
                if (m == null) break;
                if (now - (long) wanted.invoke(m) > WANTED_MS * 1_000_000L) { dropped.invoke(m); continue; }
                itsWay.invokeExact();
                ((ThreadPoolExecutor) workerVH.get()).execute(() -> {
                    try { read.invoke(m); }
                    catch (Throwable t) {
                        try { failed.invoke(m); } catch (Throwable ignored) { }
                        try { offWay.invokeExact(); } catch (Throwable ignored) { }
                    }
                });
            }
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    // upload budget: reusable per-thread meter with startNs & limits computed once per upload pass
    private static final class Meter {
        boolean active;
        long startNs, limitNs, limitBytes;
        int count;
        long placed;
        boolean over;
    }

    private static final ThreadLocal<Meter> METER = ThreadLocal.withInitial(Meter::new);

    public static void onUploadEnter() {
        if (!gate.on) return;
        try {
            ensureBound();
            Meter m = METER.get();
            VpTiers.Feed.Window w = VpTiers.Feed.window();
            double fps = w == null || !(w.budgetMs() > 0) ? 60 : 1000.0 / w.budgetMs();
            boolean stutter = VpTiers.Feed.stutter(w, VpTiers.Feed.lastHitchMs(), System.currentTimeMillis());
            m.startNs = System.nanoTime();
            m.limitNs = (long) (uploadMs(fps, VpTiers.cpu(), stutter) * 1e6);
            m.limitBytes = uploadBytes(fps, stutter);
            m.count = 0;
            m.placed = 0;
            m.over = false;
            m.active = true;
        }
        catch (ReflectiveOperationException e) { gate.off("cannot bind: " + e); }
        catch (Throwable t) { gate.fail(t); }
    }

    public static void onUploadExit() { METER.get().active = false; }

    /** PackData.bytes() exit, render thread. Over budget, from the second model on: report 4 MiB (Viewpoint's own loop ends). */
    public static long onBytes(Object data, long ret) {
        if (!gate.on) return ret;
        Meter m = METER.get();
        if (!m.active) return ret;
        try {
            m.count++;
            if (m.count >= 2 && !m.over && (m.placed > m.limitBytes || System.nanoTime() - m.startNs > m.limitNs)) m.over = true;
            if (m.over && cached(data)) return 4L << 20;
            m.placed += ret;
            return ret;
        }
        catch (Throwable t) { gate.fail(t); return ret; }
    }

    /** Cached-format models only (ucache:// keys come with Task 22; until then nothing is cached). */
    private static boolean cached(Object data) {
        if (data == null) return false;
        try {
            String a = (String) art.invoke(data);
            return a != null && a.startsWith("ucache://");
        }
        catch (Throwable t) { return false; }
    }

    /** PackModels.ceiling(long) exit: the tier cap, never above the pool's own grant. */
    public static long onCeiling(long cap) {
        if (!gate.on) return cap;
        try { return Math.min(ceilingMib(VpTiers.vram()) << 20, cap); }
        catch (Throwable t) { gate.fail(t); return cap; }
    }
}

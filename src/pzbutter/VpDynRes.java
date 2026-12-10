package pzbutter;

import java.lang.invoke.MethodHandles;

/** G5: dynamic resolution controller (pure; hooks wire it in Task 16). Held: -Dpzbutter.vp.dynamicRes=true. */
public final class VpDynRes {
    private VpDynRes() {}

    public static final AddonGate gate = Addons.vpGap("dynamicRes");

    static final int[] TIERS = {100, 85, 75, 67};

    /** False by default = frame-gen safe: an upscaler or frame generation locks the controller at 100 %. */
    static boolean frameGenUnsafe() { return Boolean.getBoolean("pzbutter.vp.dynamicResFrameGenUnsafe"); }

    static boolean locked(boolean iris, int upscaler, boolean frameGen, boolean frameGenSafe) {
        return iris || (frameGenSafe && (upscaler != 0 || frameGen));
    }

    static float effective(float userScale, int pct) {
        float c = pct / 100.0f;
        return Math.min(userScale, c);
    }

    /** One decision per sampling window. */
    static final class Controller {
        volatile int pct = 100;
        private boolean pendingVerify;
        private long blockedUntil;
        private int hotStreak, coolStreak;
        private int prevPct;
        private double prevGpu = Double.NaN, prevMedian;

        int step(VpTiers.Feed.Window w, int gpuTier, boolean locked, long nowMs) {
            if (locked) { pct = 100; pendingVerify = false; return pct; }
            double budget = w.budgetMs();
            double target = 1000.0 / budget;
            double fps = 1000.0 / w.p50Ms();
            double gpu = w.gpuMs();
            boolean gpuOk = !Double.isNaN(gpu);
            boolean boundGpu = w.bound() == VpTiers.Feed.GPU || w.bound() == VpTiers.Feed.BALANCED;
            boolean hot = (gpuOk && gpu > 0.94 * budget) || (boundGpu && fps < 0.92 * target);
            boolean cool = (!gpuOk || gpu < 0.72 * budget) && fps > 1.08 * target && w.maxMs() < 20;
            int floor = gpuTier <= 1 ? 67 : 75;
            if (pendingVerify) {
                pendingVerify = false;
                boolean ok = (gpuOk && gpu <= 0.94 * prevGpu) || w.p50Ms() <= 0.95 * prevMedian;
                if (ok) { hotStreak = 0; coolStreak = 0; return pct; }
                pct = prevPct;
                hotStreak = 0; coolStreak = 0;
                blockedUntil = nowMs + 30_000;
                return pct;
            }
            if (nowMs < blockedUntil) { hotStreak = 0; coolStreak = 0; return pct; }
            if (hot) {
                if (++hotStreak < 2) return pct;
                hotStreak = 0; coolStreak = 0;
                int next = neighbour(pct, 1);
                if (next >= floor && next != pct) {
                    prevPct = pct;
                    prevGpu = gpu;
                    prevMedian = w.p50Ms();
                    pct = next;
                    pendingVerify = true;
                }
                return pct;
            }
            if (cool && ++coolStreak >= 6) {
                coolStreak = 0; hotStreak = 0;
                pct = neighbour(pct, -1);
            }
            return pct;
        }

        /** Next entry in TIERS: +1 = down, -1 = up; clamped at the ends. */
        private static int neighbour(int value, int dir) {
            for (int i = 0; i < TIERS.length; i++) {
                if (TIERS[i] != value) continue;
                int j = Math.max(0, Math.min(TIERS.length - 1, i + dir));
                return TIERS[j];
            }
            return 100;
        }
    }

    // ---- Task 16: applying the scale through TargetFit.fit --------------------------------

    private static boolean bound;
    private static sun.misc.Unsafe U;
    private static long scaleOffset;
    private static java.lang.invoke.VarHandle fctxPipeline, pipeUpscaler, endFrameGen;
    private static java.lang.invoke.MethodHandle irisActive, vanilla;
    private static Object lastPipeline, lastFrameEnd;
    private static long entryMs, lastSeen;
    private static int userScale = -1;

    static final Controller ctrl = new Controller();

    public static synchronized void bind() throws ReflectiveOperationException, NoSuchFieldException {
        if (bound) return;
        Class<?> pipeline = AddonGate.cls("viewpoint.platform.Pipeline");
        Class<?> fctx = AddonGate.cls("viewpoint.render.FrameContext");
        Class<?> end = AddonGate.cls("viewpoint.render.FrameEnd");
        Class<?> iris = AddonGate.cls("viewpoint.platform.IrisPacks");
        Class<?> fgp = AddonGate.cls("viewpoint.render.FrameGenPass");
        java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        U = (sun.misc.Unsafe) f.get(null);
        scaleOffset = U.objectFieldOffset(pipeline.getDeclaredField("renderScale"));
        var pub = MethodHandles.publicLookup();
        fctxPipeline = pub.findVarHandle(fctx, "pipeline", pipeline);
        pipeUpscaler = pub.findVarHandle(pipeline, "upscaler", int.class);
        endFrameGen = MethodHandles.privateLookupIn(end, MethodHandles.lookup()).findVarHandle(end, "frameGen", fgp);
        irisActive = pub.unreflect(iris.getMethod("active"));
        vanilla = pub.unreflect(AddonGate.cls("viewpoint.platform.Graphics").getMethod("vanilla"));
        bound = true;
    }

    private static void ensureBound() throws ReflectiveOperationException, NoSuchFieldException { if (!bound) bind(); }

    static void setPct(int pct) { ctrl.pct = pct; }

    /** Enter hook: saves the user's bits and writes min(user, pct) into the final int for the duration of fit. */
    public static void onFitEnter(Object fc, Object frameEnd) throws Throwable {
        ensureBound();
        lastPipeline = fc == null ? lastPipeline : fctxPipeline.get(fc);
        lastFrameEnd = frameEnd == null ? lastFrameEnd : frameEnd;
        if (!gate.on || lastPipeline == null) return;
        swapIn(lastPipeline);
    }

    /** Exit hook: the user's bits go back, whatever happened inside fit. */
    public static void onFitExit() {
        if (lastPipeline == null || userScale < 0) return;
        U.putInt(lastPipeline, scaleOffset, userScale);
        userScale = -1;
    }

    static void swapIn(Object pipeline) {
        int user = U.getInt(pipeline, scaleOffset);
        int scaled = Math.min(user, ctrl.pct);
        if (scaled != user) U.putInt(pipeline, scaleOffset, scaled);
        userScale = user;
    }

    static void swapOut() {
        if (lastPipeline == null || userScale < 0) return;
        U.putInt(lastPipeline, scaleOffset, userScale);
        userScale = -1;
    }

    /** One decision per new window, on the game thread. */
    public static void frame() throws Throwable {
        if (!gate.on) { if (lastPipeline != null && userScale >= 0) swapOut(); if (ctrl.pct != 100) reset(); return; }
        if (!vanillaOn()) return;
        long now = System.currentTimeMillis();
        if (now < entryMs) return;
        VpTiers.Feed.Window w = VpTiers.Feed.window();
        if (w == null || w.atMs() == lastSeen) return;
        lastSeen = w.atMs();
        ctrl.step(w, VpTiers.gpu(), locked(iris(), upscaler(), frameGenOn(), !frameGenUnsafe()), now);
    }

    /** Back to 100 % with a fresh grace period; never throws (rides ChunkClear). */
    public static void reset() {
        ctrl.pct = 100;
        entryMs = System.currentTimeMillis() + 3000;
        lastSeen = 0;
    }

    static boolean vanillaOn() {
        try { return !(boolean) vanilla.invokeExact(); } catch (Throwable t) { return true; }
    }

    static boolean iris() {
        try { return irisActive.invoke() != null; } catch (Throwable t) { return true; }
    }

    static int upscaler() {
        try { return lastPipeline == null ? 0 : (int) pipeUpscaler.get(lastPipeline); } catch (Throwable t) { return 0; }
    }

    static boolean frameGenOn() {
        try { return lastFrameEnd != null && endFrameGen.get(lastFrameEnd) != null; } catch (Throwable t) { return false; }
    }
}

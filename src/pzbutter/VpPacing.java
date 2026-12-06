package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayDeque;
import java.util.Deque;

/** G1 frame pacing (held): Viewpoint's build and far-world work get a share of what the frame has left. */
public final class VpPacing {
    public static final AddonGate gate = VpGates.gap("framePacing");
    static final int STARVE_TICKS = 8;

    private static final Tick tick = new Tick();
    private static int starved;

    private static VarHandle budgetField;   // FarWorld.BUDGET (static)
    private static VarHandle numberValue;   // LiveSettings$Number.value (float)
    private static Object owner;            // the BUDGET Number instance, latched on first use
    private static VpSwap swap;

    private VpPacing() {}

    /** The slice this frame's Viewpoint work may take of the main thread's budget. */
    static double budgetMs(double frameMs, int throttle, boolean stutter) {
        double scale = throttle >= 2 ? 0.36 : throttle == 1 || stutter ? 0.48 : 0.62;
        return Math.max(3.5, Math.min(12, Math.min(frameMs, 1000.0 / 30) * scale));
    }

    /** Viewpoint's chunk-build budget this frame; 0 means build nothing. */
    static long buildBudgetNs(long viewpointNs, double leftMs, int arg0, boolean arg1, int starvedTicks) {
        if (starvedTicks >= STARVE_TICKS) return Math.min(viewpointNs, 500_000);
        if (leftMs <= 1.2) return 0;
        double ms = leftMs * 2 / 3;
        if (arg1 && arg0 <= 2) ms = Math.min(ms, 3.5);
        ms = Math.max(0.5, ms);
        return Math.min((long) (ms * 1e6), viewpointNs);
    }

    /** How many cooked installs Viewpoint may apply this call: the time left, in Viewpoint's own scale. */
    static int installsAllowed(double leftMs, boolean stutter) {
        double ms = leftMs * (stutter ? 0.48 / 0.62 : 1);
        return ms >= 4 ? 6 : ms >= 2.5 ? 2 : ms >= 1.2 ? 1 : 0;
    }

    /** A main-thread tick: at most one every 2 ms. */
    static final class Tick {
        private long lastNs = Long.MIN_VALUE;
        private long startNs;

        boolean enter(long nowNs) {
            if (lastNs != Long.MIN_VALUE && nowNs - lastNs <= 2_000_000) return false;
            lastNs = nowNs;
            startNs = nowNs;
            return true;
        }

        double leftMs(long nowNs, double budgetMs) { return Math.max(0, budgetMs - (nowNs - startNs) / 1e6); }
    }

    static <T> void hold(Deque<T> q, int allowed, ArrayDeque<T> held) {
        while (q.size() > allowed) held.addFirst(q.pollLast());
    }

    static <T> void putBack(Deque<T> q, ArrayDeque<T> held) {
        while (!held.isEmpty()) q.offerFirst(held.removeLast());
    }

    // ---- hook side ----

    /** @Patch.OnEnter from ChunkCache.keep / ChunkCache.update. */
    public static void onCacheEnter() {
        if (!gate.on) return;
        try { bind(); tick.enter(System.nanoTime()); } catch (Throwable t) { gate.fail(t); }
    }

    /** @Patch.OnExit from ChunkBuilds.buildBudget(int, boolean): rescale the returned nanoseconds. */
    public static long onBuildBudget(int arg0, boolean arg1, long ret) {
        if (!gate.on) return ret;
        try {
            if (!VpFeed.available()) { gate.off("needs PZ Butter"); return ret; }
            VpFeed.Window w = VpFeed.window();
            if (w == null) return ret;
            long now = System.nanoTime();
            long ns = buildBudgetNs(ret, tick.leftMs(now, w.budgetMs()), arg0, arg1, starved);
            if (ns == 0) starved++; else starved = 0;
            return ns;
        } catch (Throwable t) { gate.fail(t); return ret; }
    }

    /** @Patch.OnEnter from FarWorld.update: shrink the far-world budget while the frame is hot. */
    public static void onFarEnter() {
        if (!gate.on) return;
        try {
            bind();
            if (!VpFeed.available()) { gate.off("needs PZ Butter"); return; }
            VpFeed.Window w = VpFeed.window();
            if (w == null) return;
            if (owner == null) {
                owner = budgetField.get();
                if (owner == null) return;   // FarWorld not initialized yet
                swap = new VpSwap(numberValue, owner);
            }
            boolean hot = VpLadders.throttle() > 0 || w.p90Ms() > w.budgetMs()
                || VpFeed.stutter(w, VpFeed.lastHitchMs(), System.currentTimeMillis());
            if (hot) swap.write(0.25f);
        } catch (Throwable t) { gate.fail(t); }
    }

    /** @Patch.OnExit (also on throwable) from FarWorld.update. */
    public static void onFarExit() {
        if (!gate.on || swap == null) return;
        try { swap.restore(); } catch (Throwable t) { gate.fail(t); }
    }

    public static void bind() throws ReflectiveOperationException {
        if (budgetField != null) return;
        Class<?> fw = AddonGate.cls("viewpoint.far.FarWorld");
        Class<?> num = AddonGate.cls("viewpoint.platform.LiveSettings$Number");
        budgetField = MethodHandles.privateLookupIn(fw, MethodHandles.lookup()).findStaticVarHandle(fw, "BUDGET", num);
        numberValue = MethodHandles.privateLookupIn(num, MethodHandles.lookup()).findVarHandle(num, "value", float.class);
    }
}

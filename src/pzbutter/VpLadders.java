package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** G14 quality ladders: gpu/rcpu step ladders + main-thread throttle, with verify-or-revert.
 *  Held: -Dpzbutter.vp.ladders=true (assist: -Dpzbutter.vp.ladderAssist=true). Pure logic; Viewpoint types stay out of signatures. */
public final class VpLadders {
    private VpLadders() {}

    public static final AddonGate gate = Addons.vpGap("ladders");
    public static final AddonGate assistGate = Addons.vpGap("ladderAssist");

    private static final State live = new State();
    private static long lastSeen;
    private static int appliedThrottle;

    public static int throttle() { return gate.on ? live.throttle : 0; }
    public static float gpuScale() { return gate.on ? live.gpu : 1f; }
    public static float rcpuScale() { return gate.on ? live.rcpu : 1f; }
    /** Heavy pressure for other units (model ring etc.): deep GPU reduction or full throttle. */
    public static boolean heavy() { return gate.on && (live.gpu <= 0.3f || live.throttle == 2); }

    public static final class State {
        float gpu = 1f, rcpu = 1f;
        int throttle;
        float preGpu, preRcpu, preMedian, preP90;
        int preThrottle;
        int kind; // 0 none, 1 GPU, 2 RCPU, 3 MAIN, 4 BALANCED
        long parkedUntil;
        int failCount, cleanCount;
    }

    /** One decision per window. A verified pending step falls through so the next step can follow in the same call. */
    public static void step(State s, VpTiers.Feed.Window w, boolean vramPressure, long nowMs) {
        double target = 1000 / w.budgetMs();
        double fps = 1000 / w.p50Ms();
        double frames = w.budgetMs();
        boolean hot = fps < 0.95 * target || w.p99Ms() > 1.45 * frames;

        // ① verify the pending step (do-no-harm): cut median to ≤0.95× or p90 to ≤0.90×
        if (s.kind != 0) {
            boolean verified = w.p50Ms() <= 0.95 * s.preMedian || w.p90Ms() <= 0.90 * s.preP90;
            s.kind = 0;
            if (!verified) {
                s.gpu = s.preGpu;
                s.rcpu = s.preRcpu;
                s.throttle = s.preThrottle;
                s.failCount++;
                s.parkedUntil = nowMs + (s.failCount >= 2 ? 120_000L : 30_000L);
                return;
            }
            s.failCount = 0;
            s.cleanCount = 0;
            // verified: fall through — hot windows may step again right away
        }

        // ② VRAM pressure: immediate, no do-no-harm on this step
        if (vramPressure) {
            s.gpu = Math.max(0f, s.gpu - 0.15f);
            s.rcpu = Math.max(0f, s.rcpu - 0.1f);
            s.cleanCount = 0;
            s.kind = 0;
            return;
        }

        // ③ parked after failures
        if (s.parkedUntil > nowMs) return;

        // ④ clean recovery: fps > 1.12 target and no 20 ms hitch, three windows in a row
        if (!hot) {
            boolean clean = fps > 1.12 * target && w.maxMs() < 20;
            if (clean && ++s.cleanCount >= 3) {
                s.gpu = Math.min(1f, s.gpu + 0.08f);
                s.rcpu = Math.min(1f, s.rcpu + 0.08f);
                s.throttle = Math.max(0, s.throttle - 1);
                s.cleanCount = 0;
            }
            return;
        }

        // ⑤ hot: step the bound ladder
        boolean much = fps < 0.72 * target || w.p99Ms() > 1.9 * frames;
        s.preGpu = s.gpu;
        s.preRcpu = s.rcpu;
        s.preThrottle = s.throttle;
        s.preMedian = (float) w.p50Ms();
        s.preP90 = (float) w.p90Ms();
        s.cleanCount = 0;
        switch (w.bound()) {
            case VpTiers.Feed.GPU -> s.gpu = Math.max(0f, s.gpu - (much ? 0.22f : 0.12f));
            case VpTiers.Feed.RCPU -> s.rcpu = Math.max(0f, s.rcpu - (much ? 0.22f : 0.15f));
            case VpTiers.Feed.MAIN -> s.throttle = Math.min(2, s.throttle + 1);
            default -> {
                s.gpu = Math.max(0f, s.gpu - (much ? 0.22f : 0.12f) * 0.7f);
                s.rcpu = Math.max(0f, s.rcpu - (much ? 0.22f : 0.15f) * 0.7f);
            }
        }
        s.kind = w.bound() == VpTiers.Feed.GPU ? 1 : w.bound() == VpTiers.Feed.RCPU ? 2 : w.bound() == VpTiers.Feed.MAIN ? 3 : 4;
    }

    /** Rides the LuaTimes.frame hook (game thread). */
    public static void frame() throws Throwable {
        if (!gate.on) return;
        VpTiers.Feed.Window w = VpTiers.Feed.window();
        if (w == null) return;
        long now = System.currentTimeMillis();
        if (w.atMs() == lastSeen) return;
        lastSeen = w.atMs();
        int was = live.throttle;
        step(live, w, VpTiers.Vram.pressure(now), now);
        if (live.throttle != was || live.throttle != appliedThrottle) applyThrottle();
        if (assistGate.on) assist();
    }

    private static void applyThrottle() {
        try {
            VpQuality.knobs().throttle(live.throttle);
            appliedThrottle = live.throttle;
        } catch (Throwable t) {
            gate.fail(t);
        }
    }

    // ---- extended assist (held ladderAssist): grass Medium + corpses ≤ 128 at gpu ≤ 0.05 twice ----

    private static int armed;
    private static boolean assistOn;
    private static Object grass;
    private static MethodHandle grassGet, grassSet;
    private static int grassWas = -1;

    private static void assist() {
        float gpu = live.gpu;
        if (gpu >= 0.65f) {
            if (assistOn) {
                try {
                    restoreGrass();
                    VpQuality.knobs().reapply();
                } catch (Throwable t) {
                    assistGate.fail(t);
                }
                assistOn = false;
            }
            armed = 0;
            return;
        }
        if (gpu > 0.05f) { armed = 0; return; }
        if (++armed < 2) return;
        if (assistOn) return;
        try {
            bindGrass();
            grassWas = (int) grassGet.invoke(grass);
            if (grassWas != 2) grassSet.invoke(grass, 2);
            VpQuality.knobs().cap("viewpoint.models.Corpses", "LIMIT", 128f);
            assistOn = true;
            System.out.println("[PZ Butter Viewpoint] ladderAssist on: grass Medium, corpses capped at 128");
        } catch (Throwable t) {
            assistGate.fail(t);
        }
    }

    private static void bindGrass() throws ReflectiveOperationException {
        if (grass != null) return;
        Class<?> grassCls = AddonGate.cls("viewpoint.render.Grass");
        grass = AddonGate.staticField(grassCls, "QUALITY", AddonGate.cls("viewpoint.platform.LiveSettings$Choice")).get();
        var lk = MethodHandles.privateLookupIn(grass.getClass(), MethodHandles.lookup());
        grassGet = lk.findVirtual(grass.getClass(), "get", MethodType.methodType(int.class));
        grassSet = lk.findVirtual(grass.getClass(), "set", MethodType.methodType(void.class, int.class));
    }

    private static void restoreGrass() throws Throwable {
        if (grassWas >= 0) grassSet.invoke(grass, grassWas);
        grassWas = -1;
    }

    /** Before Viewpoint saves its settings: hand back the player's grass quality. */
    public static void assistBeforeSave() {
        if (!assistOn || grassWas < 0) return;
        try { grassSet.invoke(grass, grassWas); } catch (Throwable t) { assistGate.fail(t); }
    }

    /** After the save: put the assist value back. */
    public static void assistAfterSave() {
        if (!assistOn || grassWas < 0) return;
        try { grassSet.invoke(grass, 2); } catch (Throwable t) { assistGate.fail(t); }
    }
}

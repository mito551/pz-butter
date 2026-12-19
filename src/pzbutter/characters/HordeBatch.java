package pzbutter;

/**
 * Phase I, hordeBatch: the game's own instanced model pipeline (zombie.core.rendering.RenderList, the basicEffect_instanced shaders) is its debug-only
 * "zombieRenderInstanced" feature: Model.DrawSolid queues a draw whose model has the instanced shader, and the renderQueued flush at the end of
 * renderMovingObjects draws each model's queue in one instanced draw. Model.SwapInstancedBasic gives the instanced shader to a model drawn at least
 * hordeBatchThreshold times in the last frame. This key opens that gate outside debug mode (GL 4.3 only). The hook is a public static that never throws.
 */
public final class HordeBatch {
    private HordeBatch() {}

    static volatile boolean on;
    static volatile int threshold = 10;
    private static volatile boolean broken, thresholdSet;
    private static volatile int glState;               // 0 unknown, 1 ok, -1 no (render thread, once)

    static void init() {
        on = Settings.flag("hordeBatch") && eligiblePlatform(System.getProperty("os.name", ""));
        threshold = 10;
        glState = 0;
        dump = Settings.flag("devHordeInstanceDump");
    }

    /** The game's instanced shaders are GLSL 4.30 and its flush uses compatibility-profile GL: not on macOS. */
    static boolean eligiblePlatform(String os) { return !os.toLowerCase(java.util.Locale.ROOT).contains("mac"); }

    static boolean applied() { return FastTransform.applied.contains("hordeBatch|zombie/core/skinnedmodel/model/Model"); }

    /** Render thread: the context is GL 4.3 and not the game's 2.1 mode. Answered once. */
    static boolean glOk() {
        int g = glState;
        if (g != 0) return g > 0;
        boolean ok = false;
        try { ok = org.lwjgl.opengl.GL.getCapabilities().OpenGL43 && !zombie.core.Core.getInstance().getUseOpenGL21(); } catch (Throwable t) { /* no */ }
        glState = ok ? 1 : -1;
        if (!ok) Log.say("horde batch: needs OpenGL 4.3; stock drawing");
        return ok;
    }

    /**
     * The game flushes its draw queue (RenderList.DrawQueued entries) once, at the end of FBORenderCell.renderMovingObjects, but draws zombies in other
     * passes too. Those entries stayed queued past their render state: the game recycled their data (TextureDraw.postRender at the next clearSprites),
     * the next flush read nulled model instances (NPE in GetTexture), and the throw left ShaderBufferData.currentInstance unreset, so every later frame
     * overflowed the 128-instance buffer. Queueing is now allowed only inside the window a marker drawer opens at the start of that pass; a draw outside it
     * is made at once, the way the game draws a model to a card. Render thread, except openWindow.
     */
    static volatile boolean windowOpen;
    private static int pending, reported;
    /** C-184: draws queued inside the window (batched) against draws made at once outside it, and frames that opened a window. Counters only; render thread writes, world exit reads. */
    private static long queuedN, immediateN, windowsN;

    static final zombie.core.textures.TextureDraw.GenericDrawer OPEN = new zombie.core.textures.TextureDraw.GenericDrawer() {
        @Override public void render() { windowOpen = true; windowsN++; }
    };

    /** Game thread, first thing in renderMovingObjects: the draws that follow are flushed by this pass's renderQueued. Never throws. */
    public static void openWindow() {
        try { if (on && !broken) zombie.core.SpriteRenderer.instance.drawGeneric(OPEN); } catch (Throwable t) { /* no window: every draw is immediate */ }
    }

    /** Immediate draw dispatch; tests swap it to verify routing without a GL context. */
    static java.util.function.BiConsumer<Object, Object> drawImmediate = (s, d) ->
        zombie.core.rendering.RenderList.DrawImmediate((zombie.core.skinnedmodel.model.ModelSlotRenderData) s,
            (zombie.core.skinnedmodel.advancedanimation.AnimatedModel.AnimatedModelInstanceRenderData) d);

    /** RenderList.DrawQueued(slot, data) advice: true when the draw was made here and the queue is skipped. Never throws. */
    public static boolean immediate(Object slot, Object data) {
        try {
            if (!on || broken) return false;
            if (windowOpen && !RealWaterCoord.immediate(slot)) { pending++; queuedN++; if (dump) probe(data); return false; }
            drawImmediate.accept(slot, data);
            immediateN++;
            return true;
        } catch (Throwable t) { return false; }
    }

    /**
     * C-200 devHordeInstanceDump: what the instanced shader reads per queued draw. Its palette is MatrixPalette[60] in world space and `transform` is
     * unused, so a non-identity xfrm (suspect a) or a palette of more than 60 bones (suspect b) would stretch limbs. Counters only; render thread.
     */
    static volatile boolean dump;
    private static final org.joml.Matrix4f IDENTITY = new org.joml.Matrix4f();
    private static long probeN, nonIdentityN, over60N;
    private static int maxBones, shown;

    private static void probe(Object data) {
        var d = (zombie.core.skinnedmodel.advancedanimation.AnimatedModel.AnimatedModelInstanceRenderData) data;
        probeN++;
        int bones = d.matrixPalette == null ? 0 : d.matrixPalette.limit() / 16;
        if (bones > maxBones) maxBones = bones;
        if (bones > 60) over60N++;
        if (!IDENTITY.equals(d.xfrm)) {
            nonIdentityN++;
            if (shown++ < 3) Log.say("horde batch dump: xfrm is not identity, " + bones + " bones, " + d.xfrm.toString().replace('\n', ' '));
        }
    }

    /** World exit: how many zombie draws were batched and how many were made at once (C-184); then the counters restart. Never throws. */
    public static void report() {
        try {
            long all = queuedN + immediateN;
            if (all == 0) return;
            Log.say("horde batch: " + queuedN + " queued (batched) and " + immediateN + " immediate draws, " + (100 * queuedN / all) + " % batched, " + windowsN + " windows");
            if (dump) Log.say("horde batch dump: " + probeN + " queued instances, " + nonIdentityN + " with a non-identity xfrm, " + over60N + " with more than 60 bones, most bones " + maxBones);
            queuedN = immediateN = windowsN = 0;
            probeN = nonIdentityN = over60N = 0; maxBones = 0; shown = 0;
        } catch (Throwable t) { /* never throws */ }
    }

    /** RenderList.Reset, after the flush. Never throws. */
    public static void flushed() { windowOpen = false; pending = 0; }

    /** SpriteRenderer.postRender exit: the state is drawn. A window still open or a draw still queued means the pass never reached its flush: drop them. Never throws. */
    public static void stateEnded() {
        try {
            if (!windowOpen && pending == 0) return;
            if (pending > 0 && reported++ < 10) Log.say("horde batch: " + pending + " queued draws dropped, their pass never flushed, frame " + FrameClock.frameNo);
            if (pending > 0) zombie.core.rendering.RenderList.Reset();
            windowOpen = false;
        } catch (Throwable t) { /* never throws */ }
    }

    /** Model.SwapInstancedBasic's gate (the game's `Core.debug && zombieRenderInstanced`), render thread. */
    public static boolean swapOn() {
        try {
            if (!on || broken || !applied() || !glOk()) return false;
            if (!thresholdSet) { zombie.core.skinnedmodel.model.Model.instancingThreshold = threshold; thresholdSet = true; }
            return true;
        } catch (Throwable t) {
            broken = true;
            Log.say("horde batch: stopped (" + t + ")");
            return false;
        }
    }
}

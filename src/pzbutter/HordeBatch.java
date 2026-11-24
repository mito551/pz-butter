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
        threshold = Settings.num("hordeBatchThreshold", 10, 2, 1000);
        glState = 0;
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

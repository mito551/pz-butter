package pzbutter;

/**
 * Phase I, hordeBatch: the game's own instanced model pipeline (zombie.core.rendering.RenderList, the basicEffect_instanced shaders, the DrawQueued and
 * RenderQueued draw commands) is the game's debug-only "zombieRenderInstanced" feature. This key turns it on for zombies outside debug mode: during the
 * moving-object pass a zombie's model draw is queued instead of drawn; the flush at the pass end draws each model's queue in one instanced draw (a model
 * drawn at least hordeBatchThreshold times in the last frame gets the instanced shader; the others are drawn one by one from the queue). Draws therefore
 * happen grouped by model at the pass end, not in stock order. The hooks are public statics that never throw.
 */
public final class HordeBatch {
    private HordeBatch() {}

    static volatile boolean on;
    static volatile int threshold = 10;
    private static boolean open, broken, thresholdSet;
    static long queued, direct;

    static void init() {
        on = Settings.flag("hordeBatch") && eligiblePlatform(System.getProperty("os.name", ""));
        threshold = Settings.num("hordeBatchThreshold", 10, 2, 1000);
    }

    /** The game's instanced shaders are GLSL 4.30 and its flush uses compatibility-profile GL: not on macOS. */
    static boolean eligiblePlatform(String os) { return !os.toLowerCase(java.util.Locale.ROOT).contains("mac"); }

    /** A model draw is queued only inside a pass window, for the exact zombie class, with the feature on. */
    static boolean queueable(boolean windowOpen, boolean enabled, Class<?> characterClass, Class<?> zombieClass) {
        return windowOpen && enabled && characterClass == zombieClass;
    }

    static boolean applied() {
        var a = FastTransform.applied;
        return a.contains("hordeBatch|zombie/core/skinnedmodel/model/Model") && a.contains("hordeBatch|zombie/core/sprite/GenericSpriteRenderState")
            && a.contains("hordeBatch|zombie/iso/fboRenderChunk/FBORenderCell");
    }

    /** Model.SwapInstancedBasic: the game's `Core.debug && zombieRenderInstanced`. */
    public static boolean swapOn() { return on && !broken; }

    /** FBORenderCell.renderMovingObjects, first instruction (game thread). */
    public static void passBegin() {
        try {
            open = on && !broken && applied() && !zombie.core.Core.getInstance().getUseOpenGL21();
            if (open && !thresholdSet) { zombie.core.skinnedmodel.model.Model.instancingThreshold = threshold; thresholdSet = true; }
        } catch (Throwable t) {
            open = false;
            broken = true;
            Log.say("horde batch: stopped (" + t + ")");
        }
    }

    /** FBORenderCell.renderMovingObjects, just before the renderQueued flush command. */
    public static void passEnd() { open = false; }

    /** GenericSpriteRenderState.drawModel: the game's TextureDraw.drawModel(draw, slot), or its queued twin. */
    public static void draw(zombie.core.textures.TextureDraw td, zombie.core.skinnedmodel.ModelManager.ModelSlot slot) {
        boolean q = false;
        try {
            q = open && queueable(open, on && !broken, slot.character == null ? null : slot.character.getClass(), zombie.characters.IsoZombie.class);
        } catch (Throwable t) {
            open = false;
        }
        if (q) { queued++; zombie.core.textures.TextureDraw.DrawQueued(td, slot); }
        else { direct++; zombie.core.textures.TextureDraw.drawModel(td, slot); }
    }
}

package pzbutter;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phase I, atlasBatch: far zombies are drawn as one body-atlas quad each by the game's BodyTextureDepthDrawer, which ends every quad with a full GL tail
 * (unbind the depth texture, program 0, re-issue the cached state). Quads that follow each other directly in the command list share one tail: the game
 * thread marks a quad whose next command is another such quad, and the render thread then skips that quad's tail and pays it once, at the last quad
 * of the run (or at once, if the next quad turns out not to draw). The quads themselves, their per-quad state and their order are untouched. The hooks are
 * public statics that never throw.
 */
public final class AtlasBatch {
    private AtlasBatch() {}

    static volatile boolean on;
    private static final String DEPTH_DRAWER = "zombie.core.skinnedmodel.DeadBodyAtlas$BodyTextureDepthDrawer";
    private static final Set<Object> SKIP = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static boolean owed, marked;                        // render thread: a quad skipped its tail and the next one has not paid it yet
    static long skipped, paid;

    static void init() { on = Settings.flag("atlasBatch"); }

    static boolean applied() {
        var a = FastTransform.applied;
        return a.contains("atlasBatch|zombie/core/SpriteRenderer") && a.contains("atlasBatch|zombie/core/skinnedmodel/DeadBodyAtlas$BodyTextureDepthDrawer");
    }

    /** True when the entry just before a new command is a generic drawer of the same class: the two quads are adjacent. */
    static boolean adjacent(Object previousDrawer, Object newDrawer) {
        return previousDrawer != null && newDrawer != null && previousDrawer.getClass() == newDrawer.getClass();
    }

    // ---- game thread: SpriteRenderer.drawGeneric(drawer), before the command is added ----

    public static void queued(zombie.core.textures.TextureDraw.GenericDrawer drawer) {
        try {
            if (!on || drawer == null || !drawer.getClass().getName().equals(DEPTH_DRAWER) || !applied()) return;
            var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
            int n = st.numSprites;
            if (n <= 0 || st.sprite[n - 1] == null) return;
            Object prev = st.sprite[n - 1].drawer;
            if (adjacent(prev, drawer)) SKIP.add(prev);
        } catch (Throwable t) {
            on = false;
        }
    }

    // ---- render thread: the depth drawer's render() ----

    /** First thing in render(): true when the previous quad skipped its tail (this quad pays it if it returns without drawing). */
    public static boolean begin(Object drawer) {
        boolean o = owed;
        owed = false;
        marked = SKIP.remove(drawer);     // taken here, so an early return never leaves a stale mark on a pooled drawer
        return o;
    }

    /** After the quad is flushed: true when its tail is skipped (the next quad is adjacent). */
    public static boolean skip(Object drawer) {
        try {
            if (marked) { marked = false; owed = true; skipped++; return true; }
        } catch (Throwable t) { /* stock tail */ }
        return false;
    }

    /** The tail the game's drawer ends with, for a quad that returns early after a skipped tail. */
    public static void tail() {
        try {
            paid++;
            org.lwjgl.opengl.GL13.glActiveTexture(33985);
            org.lwjgl.opengl.GL11.glBindTexture(3553, 0);
            org.lwjgl.opengl.GL11.glDisable(3553);
            org.lwjgl.opengl.GL13.glActiveTexture(33984);
            zombie.core.ShaderHelper.glUseProgramObjectARB(0);
            zombie.core.textures.Texture.lastTextureID = -1;
            zombie.core.SpriteRenderer.ringBuffer.restoreBoundTextures = true;
            zombie.core.opengl.GLStateRenderThread.restore();
        } catch (Throwable t) {
            on = false;
        }
    }

    static final Set<Object> SKIP_FOR_TEST = SKIP;

    static void reset() { SKIP.clear(); owed = false; marked = false; }
}

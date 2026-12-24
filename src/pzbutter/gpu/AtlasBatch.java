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
 * Plan 33 B7 (atlasBatchFlush): a quad whose next command is a quad of the same body atlas also skips VBORenderer.flush(): its run stays queued in the
 * VBORenderer (with the program and the depth-blend uniform commands recorded for it, in order) and one flush at the end of the run of quads draws them all, with
 * one buffer upload instead of one per zombie. Same atlas means the same diffuse and depth textures, so the immediate GL state each quad sets is the same for the
 * whole run. A quad that returns early, and the swap, pay what is owed (flush, then tail) so no run is left queued.
 */
public final class AtlasBatch {
    private AtlasBatch() {}

    static volatile boolean on;
    private static final String DEPTH_DRAWER = "zombie.core.skinnedmodel.DeadBodyAtlas$BodyTextureDepthDrawer";
    private static final Set<Object> SKIP = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Set<Object> FLUSH_SKIP = Collections.newSetFromMap(new ConcurrentHashMap<>());
    static volatile boolean flushOn;
    private static boolean owed, marked, flushMarked, flushOwed;                        // render thread: a quad skipped its tail and the next one has not paid it yet
    static long skipped, paid, skippedFlush;

    static void init() { on = Settings.flag("atlasBatch"); flushOn = on && Settings.flag("atlasBatchFlush"); WorldExit.join("atlasBatch", AtlasBatch::reset).off(() -> on = flushOn = false).holds(() -> SKIP.size() + FLUSH_SKIP.size()); }

    static boolean applied() {
        var a = FastTransform.applied;
        return a.contains("atlasBatch|zombie/core/SpriteRenderer") && a.contains("atlasBatch|zombie/core/skinnedmodel/DeadBodyAtlas$BodyTextureDepthDrawer");
    }

    /** True when the entry just before a new command is a generic drawer of the same class: the two quads are adjacent. */
    static boolean adjacent(Object previousDrawer, Object newDrawer) {
        return previousDrawer != null && newDrawer != null && previousDrawer.getClass() == newDrawer.getClass();
    }

    /** Test seam: the atlas a body-atlas drawer draws from (its body texture's entry's atlas), null when it cannot be read. */
    static java.util.function.Function<Object, Object> atlasOf = AtlasBatch::readAtlas;

    static boolean sameAtlas(Object a, Object b) {
        Object x = atlasOf.apply(a);
        return x != null && x == atlasOf.apply(b);
    }

    private static volatile java.lang.invoke.VarHandle bodyTexture, entryOf, atlasField;
    private static volatile boolean handlesTried;

    private static Object readAtlas(Object drawer) {
        try {
            if (!handlesTried) {
                handlesTried = true;
                Class<?> d = drawer.getClass();
                var f1 = d.getDeclaredField("bodyTexture"); f1.setAccessible(true);
                var f2 = f1.getType().getDeclaredField("entry"); f2.setAccessible(true);
                var f3 = f2.getType().getDeclaredField("atlas"); f3.setAccessible(true);
                var lk = java.lang.invoke.MethodHandles.lookup();
                bodyTexture = lk.unreflectVarHandle(f1); entryOf = lk.unreflectVarHandle(f2); atlasField = lk.unreflectVarHandle(f3);
            }
            Object bt = bodyTexture == null ? null : bodyTexture.get(drawer);
            Object en = bt == null ? null : entryOf.get(bt);
            return en == null ? null : atlasField.get(en);
        } catch (Throwable t) {
            flushOn = false;
            return null;
        }
    }

    // ---- game thread: SpriteRenderer.drawGeneric(drawer), before the command is added ----

    public static void queued(zombie.core.textures.TextureDraw.GenericDrawer drawer) {
        try {
            if (!on || drawer == null || !drawer.getClass().getName().equals(DEPTH_DRAWER) || !applied()) return;
            var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
            int n = st.numSprites;
            if (n <= 0 || st.sprite[n - 1] == null) return;
            Object prev = st.sprite[n - 1].drawer;
            if (adjacent(prev, drawer)) {
                SKIP.add(prev);
                if (flushOn && sameAtlas(prev, drawer)) FLUSH_SKIP.add(prev);
            }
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
        flushMarked = FLUSH_SKIP.remove(drawer);
        return o;
    }

    /** After endRun, before the flush: true when the flush is skipped too (the next quad draws from the same atlas); the run stays queued. */
    public static boolean skipFlush(Object drawer) {
        try {
            if (flushMarked) { flushMarked = false; flushOwed = true; owed = true; skippedFlush++; return true; }
        } catch (Throwable t) { /* stock flush */ }
        return false;
    }

    /** After the quad is flushed: true when its tail is skipped (the next quad is adjacent). */
    public static boolean skip(Object drawer) {
        try {
            flushOwed = false;   // this flush drew every run still queued before it
            if (marked) { marked = false; owed = true; skipped++; return true; }
        } catch (Throwable t) { /* stock tail */ }
        return false;
    }

    /** The tail the game's drawer ends with, for a quad that returns early after a skipped tail. */
    public static void tail() {
        try {
            if (flushOwed) { flushOwed = false; zombie.core.opengl.VBORenderer.getInstance().flush(); }   // queued runs draw before the tail takes their state away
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

    static void reset() { SKIP.clear(); FLUSH_SKIP.clear(); owed = false; marked = false; flushMarked = false; flushOwed = false; }

    /** Swap start (render thread): nothing may stay queued past the frame. */
    public static void settle() {
        try { if (flushOwed || owed) { if (flushOwed) { flushOwed = false; zombie.core.opengl.VBORenderer.getInstance().flush(); } if (owed) { owed = false; tail(); } } }
        catch (Throwable t) { flushOn = false; }
    }

    static final Set<Object> FLUSH_SKIP_FOR_TEST = FLUSH_SKIP;
}

package pzbutter;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase I, renderPrewarm: once per session, on the render thread's first frame with a world and a cell, the GL objects the first horde frame would create
 * lazily are created: the game's instanced character shader (hordeBatch), the far-zombie atlas shader (atlasBatch), and with renderPrewarmOutlines the
 * outline pass's three screen-sized framebuffers. The latch is set before the work; every step is guarded on its own.
 */
final class RenderPrewarm {
    private RenderPrewarm() {}

    static volatile boolean on, outlines;
    private static boolean done;

    static void init() {
        on = Settings.flag("renderPrewarm");
        outlines = Settings.flag("renderPrewarmOutlines");
        done = false;
        WorldExit.join("renderPrewarm", RenderPrewarm::reset).off(() -> on = false);
    }

    static boolean ready(boolean enabled, boolean alreadyDone, boolean world, boolean cell) { return enabled && !alreadyDone && world && cell; }

    /** Display.swapBuffers exit, render thread. */
    static void afterSwap() {
        try {
            if (!on || done) return;
            var w = zombie.iso.IsoWorld.instance;
            if (!ready(on, done, w != null, w != null && w.getCell() != null)) return;
            run(steps());
        } catch (Throwable t) {
            done = true;
            Log.say("render prewarm: " + t);
        }
    }

    /** The latch is set first; a step that throws is logged and the later ones still run. Returns how many steps ended without a throw. */
    static int run(List<Runnable> steps) {
        done = true;
        int ok = 0;
        for (Runnable r : steps) {
            try { r.run(); ok++; } catch (Throwable t) { Log.say("render prewarm: " + t); }
        }
        return ok;
    }

    private static List<Runnable> steps() {
        var l = new ArrayList<Runnable>();
        if (HordeBatch.on) l.add(() -> { if (HordeBatch.glOk()) zombie.core.skinnedmodel.shader.ShaderManager.instance.getOrCreateShader("basicEffect", false, true); });
        if (AtlasBatch.on) l.add(RenderPrewarm::atlasShader);
        if (outlines) l.add(() -> zombie.core.skinnedmodel.model.ModelOutlines.instance.checkFBOs());
        return l;
    }

    private static void atlasShader() {
        if (zombie.core.skinnedmodel.DeadBodyAtlas.deadBodyAtlasShader != null) return;
        try {
            var c = Class.forName("zombie.core.skinnedmodel.DeadBodyAtlas$DeadBodyAtlasShader").getDeclaredConstructor(String.class);
            c.setAccessible(true);
            zombie.core.skinnedmodel.DeadBodyAtlas.deadBodyAtlasShader = (zombie.core.opengl.Shader) c.newInstance("DeadBodyAtlas");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void reset() { done = false; }
    static boolean doneForTest() { return done; }
}

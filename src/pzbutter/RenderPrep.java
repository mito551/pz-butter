package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Phase H: render preparation off the game thread. H1 visPolyAsync: the vision cone's polygon is computed by the game's own Drawer method on one daemon
 * thread, started at the top of the tile render and joined where the game would compute it. The hooks are public statics that catch Throwable; a failure
 * on the worker is sticky and the game thread computes the polygon itself from then on.
 */
public final class RenderPrep {
    private RenderPrep() {}

    static volatile boolean visOn;

    static void init() { visOn = Settings.flag("visPolyAsync"); }

    // ---- the hand-off: one task in flight, started and joined by the game thread ----

    /** A single worker thread and at most one pending task. {@link #onWorker} is true on that thread only. */
    static final class Handoff {
        private final String name;
        private ExecutorService ex;
        private volatile Thread thread;
        private Future<?> pending;
        private Object key;
        private volatile boolean failed;
        long starts, joins, waits, inline;

        Handoff(String name) { this.name = name; }

        boolean failed() { return failed; }

        boolean onWorker() { return Thread.currentThread() == thread; }

        /** Starts work for key; a task never joined is waited for first. False (nothing started) after a failure. */
        boolean start(Object k, Runnable work) {
            if (failed) return false;
            if (pending != null) { join(key); }
            if (failed) return false;
            if (ex == null) {
                ex = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, name);
                    t.setDaemon(true);
                    thread = t;
                    return t;
                });
            }
            key = k;
            starts++;
            pending = ex.submit(work);
            return true;
        }

        /** True when the work for k ran on the worker and has ended. False: not started for k (compute inline), or it failed (sticky). */
        boolean join(Object k) {
            Future<?> p = pending;
            if (p == null || key != k) { inline++; return false; }
            pending = null;
            key = null;
            try {
                if (!p.isDone()) waits++;
                p.get();
                joins++;
                return true;
            } catch (Throwable t) {
                failed = true;
                Log.say(name + ": stopped, computing inline from now on (" + (t.getCause() != null ? t.getCause() : t) + ")");
                return false;
            }
        }

        /** Test and world-exit: waits for a task in flight, forgets it. */
        void drop() {
            Future<?> p = pending;
            pending = null;
            key = null;
            if (p != null) try { p.get(); } catch (Throwable ignored) { }
        }

        void stop() { drop(); if (ex != null) ex.shutdownNow(); ex = null; thread = null; }
    }

    // ---- H1 ----

    static final Handoff VIS = new Handoff("PZButter-vispoly");

    /** The game's three conditions: one player, the vision-polygon option and the new-visibility option. */
    static boolean visAllowed(int numPlayers, boolean renderOption, boolean newVisibility) {
        return numPlayers <= 1 && renderOption && newVisibility;
    }

    private static MethodHandle calc;                      // Drawer.calculateVisibilityPolygon(int)
    private static VarHandle drawers, dirty;               // VisibilityPolygon2.drawers, Drawer.clipperPolygonsDirty
    private static VarHandle chunkLevels;                  // IsoChunk.renderLevels
    private static zombie.iso.fboRenderChunk.FBORenderLevels offScreen;
    private static boolean bound, bindFailed;

    private static void bind() {
        try {
            var vp = MethodHandles.privateLookupIn(zombie.vispoly.VisibilityPolygon2.class, MethodHandles.lookup());
            var dc = Class.forName("zombie.vispoly.VisibilityPolygon2$Drawer");
            drawers = vp.findVarHandle(zombie.vispoly.VisibilityPolygon2.class, "drawers", dc.arrayType().arrayType());
            var dl = MethodHandles.privateLookupIn(dc, MethodHandles.lookup());
            calc = dl.findVirtual(dc, "calculateVisibilityPolygon", MethodType.methodType(void.class, int.class)).asType(MethodType.methodType(void.class, Object.class, int.class));
            dirty = dl.findVarHandle(dc, "clipperPolygonsDirty", boolean.class);
            var cl = MethodHandles.privateLookupIn(zombie.iso.IsoChunk.class, MethodHandles.lookup());
            chunkLevels = cl.findVarHandle(zombie.iso.IsoChunk.class, "renderLevels", zombie.iso.fboRenderChunk.FBORenderLevels[].class);
            offScreen = new zombie.iso.fboRenderChunk.FBORenderLevels(0, null);
            bound = true;
        } catch (Throwable t) {
            bindFailed = true;
            Log.say("visPolyAsync: not available (" + t + ")");
        }
    }

    /** The worker starts only when the join and the no-create walk are in place as well. */
    static boolean visApplied() {
        var a = FastTransform.applied;
        return a.contains("visPolyAsync|zombie/vispoly/VisibilityPolygon2") && a.contains("visPolyAsync|zombie/vispoly/VisibilityPolygon2$Drawer");
    }

    /** Game thread, top of the tile render. */
    public static void visStart(int player) {
        try {
            if (!visOn || VIS.failed() || bindFailed || player < 0 || player > 3) return;
            var dbg = zombie.debug.DebugOptions.instance;
            if (!visAllowed(zombie.characters.IsoPlayer.numPlayers, dbg.fboRenderChunk.renderVisionPolygon.getValue(), dbg.useNewVisibility.getValue())) return;
            if (!visApplied()) return;
            if (!bound) { bind(); if (!bound) return; }
            Object drawer = ((Object[]) ((Object[]) drawers.get(zombie.vispoly.VisibilityPolygon2.getInstance()))[player])[zombie.core.SpriteRenderer.instance.getMainStateIndex()];
            VIS.start(drawer, () -> {
                try { calc.invokeExact(drawer, player); } catch (Throwable t) { sneaky(t); }
            });
        } catch (Throwable t) {
            visFail(t);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneaky(Throwable t) throws T { throw (T) t; }

    private static void visFail(Throwable t) {
        VIS.failed = true;
        Log.say("visPolyAsync: stopped (" + t + ")");
    }

    /** Game thread, in renderMain: true when the worker computed this drawer's polygon (the game then skips its own computation). */
    public static boolean visJoin(Object drawer, int player) {
        try {
            if (VIS.join(drawer)) return true;
            if (VIS.failed() && bound) dirty.set(drawer, true);   // a half-done polygon is computed again, whole
            return false;
        } catch (Throwable t) {
            visFail(t);
            return false;
        }
    }

    /** The Drawer's chunk walk: on the worker a chunk without render levels counts as off-screen and none are made. */
    public static zombie.iso.fboRenderChunk.FBORenderLevels levels(zombie.iso.IsoChunk c, int player) {
        if (!VIS.onWorker()) return c.getRenderLevels(player);
        var l = ((zombie.iso.fboRenderChunk.FBORenderLevels[]) chunkLevels.get(c))[player];
        return l != null ? l : offScreen;
    }

    static void reset() { VIS.drop(); }
}

package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.opengl.VBORenderer;
import zombie.core.opengl.VBORendererCommands;

/**
 * vboRunMerge (audit R-04, the batching half, for every user of VBORenderer): the world map fills each polygon as a run of its own, and
 * each run is a full set of GL state plus a draw call. A run that ends with the same state as the one before it, whose vertices follow
 * directly on that one's, and with no other command between the two, is added to it: one draw call for both, the same triangles,
 * quads or lines in the same order.
 */
@On(Threads.Kind.ANY)
public final class VboMerge {
    private VboMerge() {}

    public static final Guard guard = new Guard("vboRunMerge");
    private static final LongAdder WORK = Work.counter("vboRunMerge");

    static void init() { guard.arm(); }

    /** The state of a run a merge has to agree on, and where its vertices are. */
    interface Runs {
        ArrayList<Object> done(Object renderer);
        Object current(Object renderer);
        /** Nothing but the current run's own start is queued since the run before it ended: the queued commands' and the finished commands' lengths. */
        int queued(Object renderer);
        int finished(Object renderer);
        boolean sameState(Object a, Object b);
        int mode(Object run);
        int vertex(Object run);
        int index(Object run);
        int count(Object run);
        /** The run before grows by the current one, which goes back to the pool with its start command. */
        void join(Object renderer, Object before, Object run, int count);
    }

    static Runs runs = new GameRuns();
    private static final int LINES = 1, TRIANGLES = 4, QUADS = 7, START_RUN_BYTES = 2;

    // the renderer that ended a run last, that run, and how long its finished commands were then
    private static Object lastRenderer, lastRun;
    private static int lastFinished;

    /** endRun() starts: true = the run was added to the one before it and endRun() has nothing left to do. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean merge(Object renderer) {
        Threads.assertRender("vboRunMerge endRun");
        if (renderer != lastRenderer) return false;
        Object run = runs.current(renderer);
        ArrayList<Object> done = runs.done(renderer);
        if (run == null || done.isEmpty() || done.getLast() != lastRun) return false;
        int mode = runs.mode(run), n = runs.count(run);
        if (n == 0 || mode != TRIANGLES && mode != QUADS && mode != LINES) return false;   // strips and fans would connect
        int before = runs.count(lastRun);
        if (before == 0 || runs.vertex(lastRun) + before != runs.vertex(run) || runs.index(lastRun) + before != runs.index(run)) return false;
        if (runs.queued(renderer) != START_RUN_BYTES || runs.finished(renderer) != lastFinished || !runs.sameState(lastRun, run)) return false;
        runs.join(renderer, lastRun, run, before + n);
        WORK.increment();
        return true;
    }

    /** endRun() is over. */
    @Guarded(value = "guard", check = true)
    public static void ended(Object renderer) {
        Threads.assertRender("vboRunMerge endRun");
        ArrayList<Object> done = runs.done(renderer);
        lastRenderer = done.isEmpty() ? null : renderer;
        lastRun = done.isEmpty() ? null : done.getLast();
        lastFinished = runs.finished(renderer);
    }

    static void reset() { lastRenderer = lastRun = null; }

    private static final class GameRuns implements Runs {
        private static final class H {
            static final Class<?> RUN = type();
            static final VarHandle DONE = Game.field(VBORenderer.class, "runs", ArrayList.class), CURRENT = Game.field(VBORenderer.class, "runInProgress", RUN),
                POOL = Game.field(VBORenderer.class, "runPool", zombie.popman.ObjectPool.class),
                COMMANDS = Game.field(VBORenderer.class, "commands", VBORendererCommands.class), READY = Game.field(VBORenderer.class, "commandsReady", VBORendererCommands.class),
                VERTEX = run("startVertex", int.class), INDEX = run("startIndex", int.class), COUNT = run("vertexCount", int.class), MODE = run("mode", int.class),
                WIDTH = run("lineWidth", float.class), DEPTH = run("userDepth", float.class), TEST = run("depthTest", boolean.class),
                CLAMP_S = run("clampS", int.class), CLAMP_T = run("clampT", int.class), MIN = run("minFilter", int.class), MAG = run("magFilter", int.class),
                FORMAT = run("format", zombie.core.skinnedmodel.model.VertexBufferObject.VertexFormat.class), SHADER = run("shaderProgram", zombie.core.opengl.ShaderProgram.class),
                TEXTURE = run("textureId", zombie.core.textures.TextureID.class);
            private static Class<?> type() {
                try { return Class.forName("zombie.core.opengl.VBORenderer$Run", false, VBORenderer.class.getClassLoader()); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
            }
            /** Takes the run as Object: its class is private. */
            private static VarHandle run(String name, Class<?> t) { return Game.field(RUN, name, t); }
        }

        @SuppressWarnings("unchecked") public ArrayList<Object> done(Object r) { return (ArrayList<Object>) (ArrayList<?>) H.DONE.get((VBORenderer) r); }
        public Object current(Object r) { return H.CURRENT.get((VBORenderer) r); }
        public int queued(Object r) { return ((VBORendererCommands) H.COMMANDS.get((VBORenderer) r)).position(); }
        public int finished(Object r) { return ((VBORendererCommands) H.READY.get((VBORenderer) r)).position(); }
        public int mode(Object run) { return (int) H.MODE.get(run); }
        public int vertex(Object run) { return (int) H.VERTEX.get(run); }
        public int index(Object run) { return (int) H.INDEX.get(run); }
        public int count(Object run) { return (int) H.COUNT.get(run); }

        public boolean sameState(Object a, Object b) {
            return H.FORMAT.get(a) == H.FORMAT.get(b) && H.TEXTURE.get(a) == H.TEXTURE.get(b) && H.SHADER.get(a) == H.SHADER.get(b) && (int) H.MODE.get(a) == (int) H.MODE.get(b)
                && (float) H.WIDTH.get(a) == (float) H.WIDTH.get(b) && (float) H.DEPTH.get(a) == (float) H.DEPTH.get(b) && (boolean) H.TEST.get(a) == (boolean) H.TEST.get(b)
                && (int) H.CLAMP_S.get(a) == (int) H.CLAMP_S.get(b) && (int) H.CLAMP_T.get(a) == (int) H.CLAMP_T.get(b)
                && (int) H.MIN.get(a) == (int) H.MIN.get(b) && (int) H.MAG.get(a) == (int) H.MAG.get(b);
        }

        @SuppressWarnings("unchecked") public void join(Object r, Object before, Object run, int count) {
            H.COUNT.set(before, count);
            ((VBORendererCommands) H.COMMANDS.get((VBORenderer) r)).clear();   // held only this run's start
            H.CURRENT.set((VBORenderer) r, null);
            ((zombie.popman.ObjectPool<Object>) H.POOL.get((VBORenderer) r)).release(run);
        }
    }

    @Patch(className = "zombie.core.opengl.VBORenderer", methodName = "endRun")
    @Uses({"vboRunMerge"})
    @On(Threads.Kind.RENDER)
    public static class End {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return VboMerge.merge(self); }

        @Patch.OnExit
        public static void exit(@Patch.This Object self) { VboMerge.ended(self); }
    }
}

package pzbutter;

import java.lang.ref.Cleaner;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * G2 puddleVbo, on top of puddleCache: a chunk level's puddle squares live in a GPU buffer of their own, uploaded only when the block changed (it was
 * built again, a vertex light moved, or the depth input moved: the camera's chunk or the square jiggle). The camera's sub-pixel jiggle is not in the
 * vertices: it is a translation folded into the puddle projection. The game thread lists the frame's batches per level; the render thread draws
 * each with one indexed draw over a shared index buffer for up to 64 squares. The stock vertex layout, shader, blend and depth state are used as they
 * are. Any failure latches the key off for the session (the frame in which it happens draws no puddles).
 */
public final class PuddleVbo {
    private PuddleVbo() {}

    static volatile boolean on;
    private static volatile boolean broken;
    /** Draw commands of a planned frame carry starts from here up, far above any real RenderData index. */
    static final int VBASE = 1 << 24;
    static final int MAX_SQUARES = 64;

    /** Test seam: the game's own per-square light update. */
    static java.util.function.BiConsumer<zombie.iso.IsoPuddlesGeometry, Integer> relight = (g, player) -> g.updateLighting(player);

    static void init() { on = Settings.flag("puddleVbo"); }

    // ---- pure ----

    /** The squares of a batch that are drawn: a batch has at most one chunk level's 64. */
    static int clamp(int n) { return Math.min(n, MAX_SQUARES); }

    /** The GPU copy is made again: the first time, or the block's lights or depth input changed. */
    static boolean reupload(boolean first, boolean lightsChanged, boolean depthStale, boolean lightingFlipped) {
        return first || lightsChanged || depthStale || lightingFlipped;
    }

    /** A frame with nothing to draw sends no command. */
    static boolean emptyFrame(int squares) { return squares <= 0; }

    /** The puddle projection with the jiggle folded in: M * T(jx, jy), which sends (x, y) where the stock sends (x + jx, y + jy). */
    static org.joml.Matrix4f fold(org.joml.Matrix4f m, float jx, float jy) { return m.translate(jx, jy, 0.0f); }

    // ---- the frame's plan (game thread builds, render thread reads) ----

    /** One batch in a level's draw: the block as it was frozen, its version, and the square count. */
    static final class Seg {
        final PuddleCache.Batch b;
        final float[] snap;
        final int version, n;
        Seg(PuddleCache.Batch b, float[] snap, int version, int n) { this.b = b; this.snap = snap; this.version = version; this.n = n; }
    }

    static final class Plan {
        float jx, jy;
        int lastCount;
        private int[] starts = new int[8];
        private Seg[][] levels = new Seg[8][];
        private int n, next = VBASE;
        private final ArrayList<Seg> cur = new ArrayList<>();

        void level(Seg s) { if (s != null) cur.add(s); }

        /** Closes the level being listed: its virtual start, or -1 when it has nothing to draw. */
        int endLevel() {
            int total = 0;
            for (Seg s : cur) total += s.n;
            lastCount = total;
            if (emptyFrame(total)) { cur.clear(); return -1; }
            if (n == starts.length) { starts = Arrays.copyOf(starts, n * 2); levels = Arrays.copyOf(levels, n * 2); }
            starts[n] = next;
            levels[n++] = cur.toArray(new Seg[0]);
            int s = next;
            next += total;
            cur.clear();
            return s;
        }

        Seg[] at(int start) {
            for (int i = 0; i < n; i++) if (starts[i] == start) return levels[i];
            return null;
        }
    }

    private static final Plan[][] PLAN = new Plan[8][8];

    static boolean usable() {
        return on && !broken && FastTransform.applied.contains("puddleVbo|zombie/iso/IsoPuddles");
    }

    /** A new plan for the state and player, or null (and no plan left from before) when the stock path draws. */
    static Plan begin(int state, int player) {
        if (state < 0 || state >= 8 || player < 0 || player >= 8) return null;
        if (!usable()) { PLAN[state][player] = null; return null; }
        return new Plan();
    }

    static void publish(int state, int player, Plan p) { PLAN[state][player] = p; }

    /** The game thread's view of one chunk level batch for this frame: the frozen block, made again when something it holds moved. */
    static Seg seg(PuddleCache.Batch b, PuddleCache.Fr f, int player) {
        int n = clamp(b.n);
        if (n == 0) return null;
        boolean first = b.snap == null;
        boolean lit = false;
        if (!f.noLight) {
            if (b.lastCol == null || b.lastCol.length != n * 4) { b.lastCol = new int[n * 4]; lit = true; }
            for (int i = 0; i < n; i++) {
                relight.accept(b.geos[i], player);
                int[] col = b.colors[i];
                for (int v = 0; v < 4; v++) if (b.lastCol[i * 4 + v] != col[v]) { lit = true; b.lastCol[i * 4 + v] = col[v]; }
            }
        }
        if (reupload(first, lit, PuddleCache.depthStale(b, f), b.snapNoLight != f.noLight)) {
            PuddleCache.patch(b, f, -1);   // the jiggle in f is zero; the lights were updated above
            b.snap = Arrays.copyOf(b.block, n * 32);
            b.snapNoLight = f.noLight;
            b.version++;
        }
        return new Seg(b, b.snap, b.version, n);
    }

    static void reset() { Arrays.stream(PLAN).forEach(a -> Arrays.fill(a, null)); }

    static void fail() { broken = true; reset(); }

    // ---- hooks (render thread) ----

    private static Plan plan(int state, int player) {
        return state >= 0 && state < 8 && player >= 0 && player < 8 ? PLAN[state][player] : null;
    }

    /**
     * IsoPuddles.puddlesGeometry(start, count): true when the draw was made here. A start in the virtual range always ends the call (a stock draw of it
     * would read past the render data), drawing nothing when the plan is gone.
     */
    public static boolean draw(int start, int count) {
        if (start < VBASE) return false;
        try {
            var sr = zombie.core.SpriteRenderer.instance;
            Plan p = plan(sr.getRenderStateIndex(), sr.getRenderingPlayerIndex());
            Seg[] segs = p == null || broken ? null : p.at(start);
            if (segs != null) { mvp(p); Gl.draw(segs); }
        } catch (Throwable t) {
            fail();
            Log.say("puddle vbo: stopped (" + t + ")");
        }
        return true;
    }

    /** The puddle shader's ModelViewProjection with the frame's jiggle folded into the projection, as RenderPuddles sets it without. Only planned draws pass here. */
    private static void mvp(Plan p) {
        var core = zombie.core.Core.getInstance();
        var m = core.projectionMatrixStack.alloc();
        m.set(core.projectionMatrixStack.peek());
        fold(m, p.jx, p.jy);
        core.projectionMatrixStack.push(m);
        try {
            zombie.core.skinnedmodel.model.VertexBufferObject.setModelViewProjection(zombie.iso.IsoPuddles.getInstance().effect.getProgram());
        } finally {
            core.projectionMatrixStack.pop();
        }
    }

    /** The render thread's side: buffer ids, the staging buffer, the index buffer. */
    static final class Gpu {
        int id, version = -1;
    }

    private record Free(Gpu g) implements Runnable { public void run() { if (g.id != 0) DEAD.add(g.id); } }

    private static final ConcurrentLinkedQueue<Integer> DEAD = new ConcurrentLinkedQueue<>();
    private static final Cleaner CLEANER = Cleaner.create();

    static final class Gl {
        private static int indexBuffer;
        private static FloatBuffer staging;

        static void draw(Seg[] segs) {
            if (indexBuffer == 0) {
                indexBuffer = org.lwjgl.opengl.GL15.glGenBuffers();
                var idx = org.lwjgl.BufferUtils.createShortBuffer(MAX_SQUARES * 6);
                for (int q = 0, v = 0; q < MAX_SQUARES; q++, v += 4) idx.put((short) v).put((short) (v + 1)).put((short) (v + 2)).put((short) v).put((short) (v + 2)).put((short) (v + 3));
                idx.flip();
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
                org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, idx, org.lwjgl.opengl.GL15.GL_STATIC_DRAW);
                staging = org.lwjgl.BufferUtils.createFloatBuffer(MAX_SQUARES * 32);
            }
            for (Integer d; (d = DEAD.poll()) != null; ) org.lwjgl.opengl.GL15.glDeleteBuffers(d);
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(4);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(5);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(6);
            org.lwjgl.opengl.GL11.glDepthMask(false);
            org.lwjgl.opengl.GL11.glBlendFunc(770, 771);
            org.lwjgl.opengl.GL11.glEnable(2929);
            org.lwjgl.opengl.GL11.glDepthFunc(515);
            for (Seg s : segs) {
                Gpu g = (Gpu) s.b.gpu;
                if (g == null) {
                    s.b.gpu = g = new Gpu();
                    g.id = org.lwjgl.opengl.GL15.glGenBuffers();
                    CLEANER.register(s.b, new Free(g));
                }
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, g.id);
                if (g.version != s.version) {
                    staging.clear();
                    staging.put(s.snap, 0, s.n * 32).flip();
                    org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, staging, org.lwjgl.opengl.GL15.GL_DYNAMIC_DRAW);
                    g.version = s.version;
                }
                org.lwjgl.opengl.GL20.glVertexAttribPointer(2, 1, 5126, true, 32, 0L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(3, 1, 5126, true, 32, 4L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(4, 1, 5126, true, 32, 8L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(5, 1, 5126, true, 32, 12L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, 5126, false, 32, 16L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 4, 5121, true, 32, 24L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(6, 1, 5126, true, 32, 28L);
                org.lwjgl.opengl.GL11.glDrawElements(4, s.n * 6, 5123, 0L);
            }
            org.lwjgl.opengl.GL20.glDisableVertexAttribArray(4);
            org.lwjgl.opengl.GL20.glDisableVertexAttribArray(5);
            org.lwjgl.opengl.GL20.glDisableVertexAttribArray(6);
        }
    }
}

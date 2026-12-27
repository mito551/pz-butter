package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * F4 zoomRetain: a chunk level that leaves the screen keeps its texture while it is within the widest zoom's view (the high-res one only within
 * the widest zoom below 0.75). A level coming back is not redrawn all at once: it is pending until a per-frame plan (nearest the camera first,
 * zoomRebakeBudget at most) allows it; meanwhile its old texture is drawn, except that object, item and obscuring dirt (and a texture never
 * drawn) redraw at once. Only the levels' own flags are used: dirt keeps accumulating on the level while it is off screen.
 */
public final class ZoomRetain {
    private ZoomRetain() {}

    static volatile boolean on;
    static int budgetMax = 12, frameMs = 10;
    static int budget = budgetMax;
    static long lastFrameAt;
    static float lastFrameMs;

    static void init() {
        on = Settings.flag("zoomRetain");
        budgetMax = 12;
        frameMs = 10;
        reset();
        WorldExit.join("zoomRetain", ZoomRetain::reset).off(() -> on = false).holds(() -> { int n = 0; for (State s : state) n += s.pending.size() + s.allowed.size(); return n; });
    }

    /** Per player: chunk -> levels pending (bit level + 32) and levels the plan allowed. */
    static final class State {
        final IdentityHashMap<IsoChunk, long[]> pending = new IdentityHashMap<>(), allowed = new IdentityHashMap<>();
    }
    static final State[] state = {new State(), new State(), new State(), new State()};

    static void reset() {
        for (State s : state) { s.pending.clear(); s.allowed.clear(); }
        budget = budgetMax; lastFrameAt = 0; lastFrameMs = 0;
    }

    static long bit(int level) { return 1L << (level + 32 & 63); }

    static boolean has(IdentityHashMap<IsoChunk, long[]> m, IsoChunk c, int level) {
        if (m.isEmpty()) return false;
        long[] v = m.get(c);
        return v != null && (v[0] & bit(level)) != 0;
    }

    static void set(IdentityHashMap<IsoChunk, long[]> m, IsoChunk c, int level) {
        m.computeIfAbsent(c, k -> new long[1])[0] |= bit(level);
    }

    static void clear(IdentityHashMap<IsoChunk, long[]> m, IsoChunk c, int level) {
        if (m.isEmpty()) return;
        long[] v = m.get(c);
        if (v == null) return;
        v[0] &= ~bit(level);
        if (v[0] == 0) m.remove(c);
    }

    // ---- game access ----

    interface Screen {
        /** {x, y, w, h} of the level's render bounds at the current zoom (valid after calculateOnScreen), screen size {w, h}. */
        float[] bounds(FBORenderLevels l, int level, int p);
        float zoomWide(int p, boolean highRes);
        float zoomCur(int p);
    }

    private static VarHandle rx, ry, rw, rh, levelsH;
    static Screen screen = new Screen() {
        public float[] bounds(FBORenderLevels l, int level, int p) {
            if (rx == null) {
                rx = Game.field(FBORenderLevels.class, "renderX", float.class); ry = Game.field(FBORenderLevels.class, "renderY", float.class);
                rw = Game.field(FBORenderLevels.class, "renderW", float.class); rh = Game.field(FBORenderLevels.class, "renderH", float.class);
            }
            l.calculateOnScreen(level);
            return new float[] {(float) rx.get(l), (float) ry.get(l), (float) rw.get(l), (float) rh.get(l),
                                zombie.iso.IsoCamera.getScreenWidth(p), zombie.iso.IsoCamera.getScreenHeight(p)};
        }
        public float zoomWide(int p, boolean highRes) {
            // a larger zoom shows more of the map: the widest is the largest level, and for the high-res texture the largest below 0.75
            var buf = zombie.core.Core.getInstance().offscreenBuffer;
            if (!highRes) return buf.getMaxZoom();
            if (levelsH == null) levelsH = Game.field(zombie.core.textures.MultiTextureFBO2.class, "zoomLevels", float[].class);
            float best = 0;
            if (levelsH != null) for (float z : (float[]) levelsH.get(buf)) if (z < 0.75f && z > best) best = z;
            return best;
        }
        public float zoomCur(int p) { return zombie.core.Core.getInstance().getZoom(p); }
    };

    static boolean keep(FBORenderLevels l, int level, int p, boolean highRes) {
        float wide = screen.zoomWide(p, highRes);
        if (wide <= 0) return false;
        float[] b = screen.bounds(l, level, p);
        // keepRect scales the bounds by (its 8th argument / its 7th): here the world on screen grows with the zoom value, so that is current / widest
        return BakeMisc.keepRect(b[0], b[1], b[2], b[3], b[4], b[5], wide, screen.zoomCur(p));
    }

    // ---- hooks ----

    /** Where stock frees all of a level's textures because it is off screen: the ones inside the keep rectangle stay. */
    public static void release(FBORenderLevels l, int level, IsoChunk c, int p) {
        try {
            if (on && p >= 0 && p < state.length) {
                clear(state[p].pending, c, level); clear(state[p].allowed, c, level);
                var normal = l.getFBOForLevel(level, 1.0f);
                var high = l.getFBOForLevel(level, 0.5f);
                boolean keepN = normal != null && keep(l, level, p, false);
                boolean keepH = high != null && high != normal && keep(l, level, p, true);
                if (keepN || keepH) {
                    if (normal != null && !keepN) l.freeFBO(normal);
                    if (high != null && high != normal && !keepH) l.freeFBO(high);
                    return;
                }
            }
        } catch (Throwable t) { fail(t); }
        l.freeFBOsForLevel(level);
    }

    /** Where stock frees a level because nothing on it is visible (occlusion): everything goes, and the level no longer waits. */
    public static void drop(FBORenderLevels l, int level, IsoChunk c, int p) {
        try {
            if (p >= 0 && p < state.length) { clear(state[p].pending, c, level); clear(state[p].allowed, c, level); }
        } catch (Throwable t) { fail(t); }
        l.freeFBOsForLevel(level);
    }

    /** Where stock marks a level that came back on screen for a full redraw: a level that kept a texture waits for the plan instead. */
    public static void returned(FBORenderLevels l, int level, long flags, IsoChunk c, int p, float zoom) {
        try {
            if (on && p >= 0 && p < state.length && l.getFBOForLevel(level, zoom) != null && !l.isDirty(level, BakeMisc.URGENT, zoom)) {
                set(state[p].pending, c, level);
                return;
            }
        } catch (Throwable t) { fail(t); }
        l.invalidateLevel(level, flags);
    }

    /** Start of checkNewlyOnScreenChunks: the frame's plan. */
    public static void plan(int p) {
        try {
            if (!on || p < 0 || p >= state.length) return;
            if (p == 0) {
                long now = System.nanoTime();
                if (lastFrameAt != 0) lastFrameMs = (now - lastFrameAt) / 1e6f;
                lastFrameAt = now;
                budget = BakeMisc.planBudget(budget, lastFrameMs, frameMs, budgetMax);
            }
            var s = state[p];
            s.allowed.clear();
            if (s.pending.isEmpty()) return;
            var pl = zombie.characters.IsoPlayer.players[p];
            if (pl == null) return;
            // levels that left the screen, or chunks that were unloaded, stop waiting
            for (var it = s.pending.entrySet().iterator(); it.hasNext();) {
                var e = it.next();
                IsoChunk c = e.getKey();
                if (!c.loaded) { it.remove(); continue; }
                var rl = c.getRenderLevels(p);
                for (int l = c.minLevel; l <= c.maxLevel; l++) if ((e.getValue()[0] & bit(l)) != 0 && !rl.isOnScreen(l)) e.getValue()[0] &= ~bit(l);
                if (e.getValue()[0] == 0) it.remove();
            }
            if (s.pending.isEmpty()) return;
            ArrayList<IsoChunk> cs = new ArrayList<>();
            ArrayList<Integer> ls = new ArrayList<>();
            ArrayList<Double> ds = new ArrayList<>();
            for (var e : s.pending.entrySet()) {
                IsoChunk c = e.getKey();
                double dx = c.wx * 8 + 4 - pl.getX(), dy = c.wy * 8 + 4 - pl.getY();
                for (int l = c.minLevel; l <= c.maxLevel; l++)
                    if ((e.getValue()[0] & bit(l)) != 0) { cs.add(c); ls.add(l); ds.add(dx * dx + dy * dy); }
            }
            double[] d = ds.stream().mapToDouble(Double::doubleValue).toArray();
            for (int i : BakeMisc.planNearest(d, budget)) set(s.allowed, cs.get(i), ls.get(i));
        } catch (Throwable t) { fail(t); }
    }

    /** renderOneLevel's begin call: a waiting level draws its old texture unless urgent dirt or the plan lets it bake. */
    public static boolean begin(FBORenderChunkManager m, IsoChunk c, int level, float zoom, boolean a, boolean b) {
        try {
            if (on) {
                int p = zombie.iso.IsoCamera.frameState.playerIndex;
                if (p >= 0 && p < state.length && has(state[p].pending, c, level)) {
                    var l = c.getRenderLevels(p);
                    if (!has(state[p].allowed, c, level) && !l.isDirty(level, BakeMisc.URGENT, zoom) && BakeHold.preamble(m, l, level, zoom)) return false;   // stock's preamble: end follows (C-183)
                    clear(state[p].pending, c, level); clear(state[p].allowed, c, level);
                }
            }
        } catch (Throwable t) { fail(t); }
        return m.beginRenderChunkLevel(c, level, zoom, a, b);
    }

    private static boolean warned;
    private static void fail(Throwable t) {
        if (!warned) { warned = true; Log.say("zoom retain off: " + t); }
        on = false;
        reset();
    }
}

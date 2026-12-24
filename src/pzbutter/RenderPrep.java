package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// TODO: Variant rounds (V-006)
/**
 * Phase H: render preparation off the game thread. H1 visPolyAsync: the vision cone's polygon is computed by the game's own Drawer method on one daemon
 * thread, started at the top of the tile render and joined where the game would compute it. The hooks are public statics that catch Throwable; a failure
 * on the worker is sticky and the game thread computes the polygon itself from then on.
 */
public final class RenderPrep {
    private RenderPrep() {}

    static volatile boolean visOn, countOn, countDev, charOn;

    static void init() {
        visOn = Settings.flag("visPolyAsync");
        countOn = Settings.flag("occlusionCountParallel");
        countDev = Settings.flag("devOcclusionCountCheck");
        charOn = Settings.flag("charDrawPrep");
        WorldExit.join("visPolyAsync", VIS::drop).off(() -> visOn = false).beforeToo();
        WorldExit.join("occlusionCountParallel", () -> { for (var m : DONE) m.clear(); }).off(() -> countOn = false).holds(() -> { int n = 0; for (var m : DONE) n += m.size(); return n; }).beforeToo();
        WorldExit.join("charDrawPrep", BOOK::clear).off(() -> charOn = false).holds(BOOK::size).beforeToo();
    }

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
                    Thread t = Threads.daemon(r, name);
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
            if (p == null) { inline++; return false; }
            if (key != k) { drop(); inline++; return false; }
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
            var vp = Game.lookup(zombie.vispoly.VisibilityPolygon2.class);
            var dc = Class.forName("zombie.vispoly.VisibilityPolygon2$Drawer");
            drawers = vp.findVarHandle(zombie.vispoly.VisibilityPolygon2.class, "drawers", dc.arrayType().arrayType());
            var dl = Game.lookup(dc);
            calc = dl.findVirtual(dc, "calculateVisibilityPolygon", MethodType.methodType(void.class, int.class)).asType(MethodType.methodType(void.class, Object.class, int.class));
            dirty = dl.findVarHandle(dc, "clipperPolygonsDirty", boolean.class);
            var cl = Game.lookup(zombie.iso.IsoChunk.class);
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
            boolean was = VIS.failed();
            if (VIS.join(drawer)) return true;
            if (!was && VIS.failed() && bound) dirty.set(drawer, true);   // the failing frame's half-done polygon is computed again, whole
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


    // ---- H2 occlusionCountParallel ----

    /** The occlusion grid of the frame: cells for x in [x1, x2], y in [y1, y2], row-major. */
    record Grid(int[] cells, int x1, int y1, int x2, int y2) {}

    /** The renderable squares (those the cutaway flags let through) of one level of one chunk: their world x and y into xs, ys; returns how many. */
    interface Source { int squares(int z, int[] xs, int[] ys); }

    /** The stock FBORenderOcclusion.isOccluded(x, y, z) on a local test value (stock writes it into a field first): ten grid cells must all be above z. */
    static boolean occluded(Grid g, int x, int y, int z) {
        return cell(g, x, y, z) && cell(g, x - 1, y - 1, z) && cell(g, x - 2, y - 2, z) && cell(g, x - 3, y - 3, z) && cell(g, x - 1, y, z)
            && cell(g, x, y - 1, z) && cell(g, x - 2, y - 1, z) && cell(g, x - 1, y - 2, z) && cell(g, x - 3, y - 2, z) && cell(g, x - 2, y - 3, z);
    }

    private static boolean cell(Grid g, int x, int y, int z) {
        int ix = x - z * 3 - g.x1, iy = y - z * 3 - g.y1;
        if (ix < 0 || iy < 0 || ix > g.x2 - g.x1 || iy > g.y2 - g.y1) return false;
        return g.cells[ix + iy * (g.x2 - g.x1 + 1)] > z;
    }

    /** The stock calculateRenderedSquaresCount over levels z0..z1; cheap (the debug option) answers 1 at the first square that is drawn. */
    static int count(Grid g, boolean cheap, int z0, int z1, Source src) {
        int[] xs = new int[64], ys = new int[64];
        int n = 0;
        for (int z = z0; z <= z1; z++) {
            int m = src.squares(z, xs, ys);
            for (int i = 0; i < m; i++) {
                if (occluded(g, xs[i], ys[i], z)) continue;
                if (cheap) return 1;
                n++;
            }
        }
        return n;
    }

    static Source source(zombie.iso.IsoChunk c, int player) {
        return (z, xs, ys) -> {
            var cd = c.getCutawayDataForLevel(z);
            int n = 0;
            for (var sq : c.getSquaresForLevel(z)) if (cd.shouldRenderSquare(player, sq)) { xs[n] = sq.x; ys[n] = sq.y; n++; }
            return n;
        };
    }

    static final int GROUP = 8;                                          // counts per frame-batch task

    private static final java.util.IdentityHashMap<Object, Long>[] DONE = newDone();
    private static final Grid[] GRID = new Grid[4];
    private static int failures, devBad;
    private static boolean countBroken;
    private static VarHandle gCells, gX1, gY1, gX2, gY2;
    private static zombie.iso.IsoChunk[] tc = new zombie.iso.IsoChunk[256];
    private static zombie.iso.fboRenderChunk.FBORenderLevels[] tl = new zombie.iso.fboRenderChunk.FBORenderLevels[256];
    private static int[] tz = new int[256], tn = new int[256];

    @SuppressWarnings("unchecked")
    private static java.util.IdentityHashMap<Object, Long>[] newDone() {
        var a = (java.util.IdentityHashMap<Object, Long>[]) new java.util.IdentityHashMap[4];
        for (int i = 0; i < 4; i++) a[i] = new java.util.IdentityHashMap<>();
        return a;
    }

    static boolean countApplied() { return FastTransform.applied.contains("occlusionCountParallel|zombie/iso/fboRenderChunk/FBORenderCell"); }

    private static Grid grid() throws Throwable {
        if (gCells == null) {
            var oc = zombie.iso.fboRenderChunk.FBORenderOcclusion.class;
            var lk = Game.lookup(oc);
            gX1 = lk.findVarHandle(oc, "occludedGridX1", int.class);
            gY1 = lk.findVarHandle(oc, "occludedGridY1", int.class);
            gX2 = lk.findVarHandle(oc, "occludedGridX2", int.class);
            gY2 = lk.findVarHandle(oc, "occludedGridY2", int.class);
            gCells = lk.findVarHandle(oc, "occludedGrid", int[].class);
        }
        var o = zombie.iso.fboRenderChunk.FBORenderOcclusion.getInstance();
        return new Grid((int[]) gCells.get(o), (int) gX1.get(o), (int) gY1.get(o), (int) gX2.get(o), (int) gY2.get(o));
    }

    /**
     * Game thread, top of the tile render: when the occlusion grid was rebuilt this frame, the rendered-squares count of every on-screen chunk level is
     * worked out as one batch (workers read only; the game thread stores the counts), and renderOneLevel then skips its own count for those levels.
     */
    public static void countStart(java.util.ArrayList<?> chunks, boolean changed, int player) {
        if (player < 0 || player > 3) return;
        try {
            DONE[player].clear();
            if (!countOn || countBroken || !changed || !countApplied()) return;
            Grid g = grid();
            if (g.cells == null) return;
            boolean cheap = zombie.debug.DebugOptions.instance.cheapOcclusionCount.getValue();
            int n = 0;
            for (int i = 0; i < chunks.size(); i++) {
                var c = (zombie.iso.IsoChunk) chunks.get(i);
                if (c == null || !c.IsOnScreen(true) || c.lightingNeverDone[player]) continue;   // renderOneChunk's own early outs
                var lv = c.getRenderLevels(player);
                for (int z = c.minLevel; z <= c.maxLevel; z++) {
                    if (!lv.isOnScreen(z) || z != lv.getMinLevel(z)) continue;
                    for (int q = lv.getMinLevel(z); q <= lv.getMaxLevel(z); q++) c.getCutawayDataForLevel(q);   // made here: a worker would insert into the chunk's map
                    if (n == tc.length) grow();
                    tc[n] = c; tl[n] = lv; tz[n] = z;
                    n++;
                }
            }
            if (n == 0) return;
            int total = n;
            FrameBatch.run((total + GROUP - 1) / GROUP, k -> {
                for (int t = k * GROUP; t < Math.min(total, k * GROUP + GROUP); t++) {
                    var lv = tl[t];
                    tn[t] = count(g, cheap, lv.getMinLevel(tz[t]), lv.getMaxLevel(tz[t]), source(tc[t], player));
                }
            });
            var done = DONE[player];
            for (int t = 0; t < total; t++) {
                tl[t].setRenderedSquaresCount(tz[t], tn[t]);
                done.merge(tl[t], 1L << (tz[t] + 32), (a, b) -> a | b);
                tc[t] = null; tl[t] = null;
            }
            GRID[player] = g;
            failures = 0;
        } catch (Throwable t) {
            DONE[player].clear();
            for (int i = 0; i < tc.length; i++) { tc[i] = null; tl[i] = null; }
            Log.say("occlusionCountParallel: the count stays on the game thread this frame (" + t + ")");
            if (++failures >= 3) { countBroken = true; Log.say("occlusionCountParallel: stopped for the session"); }
        }
    }

    private static void grow() {
        int m = tc.length * 2;
        tc = java.util.Arrays.copyOf(tc, m); tl = java.util.Arrays.copyOf(tl, m); tz = java.util.Arrays.copyOf(tz, m); tn = java.util.Arrays.copyOf(tn, m);
    }

    /** renderOneLevel's count condition: the stock `occlusionChanged`, and not already counted by countStart for exactly this level. */
    public static boolean keep(boolean changed, zombie.iso.fboRenderChunk.FBORenderLevels levels, int z, int player) {
        if (!changed) return false;
        try {
            if (player < 0 || player > 3) return true;
            Long m = DONE[player].get(levels);
            if (m == null || z < -32 || z > 31 || (m >> (z + 32) & 1L) == 0) return true;
            if (countDev) devCheck(levels, z, player);
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    /** devOcclusionCountCheck: the count made earlier is made again here, in the stock place, and compared. */
    private static void devCheck(zombie.iso.fboRenderChunk.FBORenderLevels lv, int z, int player) {
        Grid g = GRID[player];
        if (g == null) return;
        int again = count(g, zombie.debug.DebugOptions.instance.cheapOcclusionCount.getValue(), lv.getMinLevel(z), lv.getMaxLevel(z), source(lv.getChunk(), player));
        int had = lv.getRenderedSquaresCount(z);
        if (again != had && devBad++ < 10) Log.say("occlusionCountParallel: count " + had + " but " + again + " at the render (chunk " + lv.getChunk().wx + "," + lv.getChunk().wy + " level " + z + ")");
        devChecked++;
    }

    static long devChecked;

    static boolean countBrokenForTest() { return countBroken; }
    static void countResetForTest() { countBroken = false; failures = 0; }

    // ---- H3 charDrawPrep ----

    /** One zombie's prepared draw data: the slot, the data built by a worker (null until built or after a failure), whether the draw took it. */
    static final class Entry {
        final Object slot, model;
        final int id;
        Object data;
        boolean taken, bad;
        Entry(Object slot, int id, Object model) { this.slot = slot; this.id = id; this.model = model; }
    }

    /** The frame's prepared entries by slot id, and the models whose lights a worker already updated this frame. */
    static final class Book {
        private Entry[] byId = new Entry[256];
        private final java.util.ArrayList<Entry> list = new java.util.ArrayList<>();
        private final java.util.IdentityHashMap<Object, Boolean> lighted = new java.util.IdentityHashMap<>();
        int leftovers, takes;

        boolean add(Entry e) {
            if (e.id < 0) return false;
            if (e.id >= byId.length) byId = java.util.Arrays.copyOf(byId, Math.max(e.id + 1, byId.length * 2));
            byId[e.id] = e;
            list.add(e);
            return true;
        }

        /** The built data of the slot, once; null when none, for another slot object, or already taken. */
        Object take(Object slot, int id) {
            if (id < 0 || id >= byId.length) return null;
            Entry e = byId[id];
            if (e == null || e.slot != slot || e.data == null || e.taken || e.bad) return null;
            e.taken = true;
            takes++;
            return e.data;
        }

        void lights(Object model) { lighted.put(model, Boolean.TRUE); }

        /** True once for a model whose lights a worker updated: the game's own update of this frame is then not made again. */
        boolean lightsDone(Object model) { return !lighted.isEmpty() && lighted.remove(model) != null; }

        /** Entries built and never taken, then everything forgotten. */
        java.util.List<Entry> finish() {
            var out = new java.util.ArrayList<Entry>();
            for (Entry e : list) if (e.data != null && !e.taken) out.add(e);   // bad ones too: built far enough to need their post-render
            leftovers += out.size();
            clear();
            return out;
        }

        void clear() {
            java.util.Arrays.fill(byId, null);
            list.clear();
            lighted.clear();
        }

        boolean empty() { return list.isEmpty(); }

        int size() { return list.size(); }
    }

    static final Book BOOK = new Book();
    private static boolean charBroken, charBound;
    private static MethodHandle shouldRender;                                    // FBORenderCell.shouldRenderSquare(IsoGridSquare)
    static final int CHAR_GROUP = 4;                                            // zombies per frame-batch task

    static boolean charApplied() {
        var a = FastTransform.applied;
        return a.contains("charDrawPrep|zombie/core/textures/TextureDraw") && a.contains("charDrawPrep|zombie/core/skinnedmodel/model/ModelInstance")
            && a.contains("charDrawPrep|zombie/core/skinnedmodel/model/ModelInstance$PlayerData") && a.contains("charDrawPrep|zombie/iso/IsoGridSquare");
    }

    /** A zombie the stock render would draw as a model through renderActiveModel: the game's own guards of renderMovingObject and render, as far as they are cheap and exact. */
    private static boolean candidate(zombie.iso.IsoMovingObject o, int player, zombie.iso.fboRenderChunk.FBORenderCell cell) throws Throwable {
        if (o.getClass() != zombie.characters.IsoZombie.class) return false;
        var z = (zombie.characters.IsoZombie) o;
        var sq = z.getCurrentSquare();
        if (sq == null || !z.isOnScreen() || sq.getLightInfo(player) == null) return false;
        if (!(boolean) shouldRender.invokeExact(cell, sq)) return false;
        if (z.isFakeDead() || !z.getDoRender() || z.isSpriteInvisible() || z.isSeatedInVehicle() || z.isAlphaAndTargetZero() || z.isAlphaZero()) return false;
        if (z.getZ() - (float) Math.floor(z.getZ()) > 0.2f) return false;   // the light update then refreshes the square above (a shared native buffer): stock path
        var sprite = z.legsSprite;
        if (sprite == null || !sprite.hasActiveModel()) return false;
        var slot = sprite.modelSlot;
        return slot.model != null && slot.model.object != null && zombie.debug.DebugOptions.instance.isoSprite.renderModels.getValue();
    }

    /** Game thread, the moving-object pass begins: the on-screen model zombies' draw data is built as one frame-worker batch. */
    public static void charStart() {
        try {
            charFinish();
            if (!charOn || charBroken || FrameBatch.width() <= 1 || !charApplied()) return;
            if (!GameCompat.fboRenderChunk() || zombie.network.GameServer.server || zombie.iso.fboRenderChunk.FBORenderCell.instance.renderDebugChunkState) return;
            if (!charBound) {
                var cl = Game.lookup(zombie.iso.fboRenderChunk.FBORenderCell.class);
                shouldRender = cl.findVirtual(zombie.iso.fboRenderChunk.FBORenderCell.class, "shouldRenderSquare", MethodType.methodType(boolean.class, zombie.iso.IsoGridSquare.class))
                    .asType(MethodType.methodType(boolean.class, zombie.iso.fboRenderChunk.FBORenderCell.class, zombie.iso.IsoGridSquare.class));
                charBound = true;
            }
            int player = zombie.iso.IsoCamera.frameState.playerIndex;
            var cell = zombie.iso.fboRenderChunk.FBORenderCell.instance;
            var list = new java.util.ArrayList<zombie.characters.IsoZombie>();
            for (var o : zombie.iso.IsoWorld.instance.getCell().getObjectList()) {
                if (candidate(o, player, cell)) list.add((zombie.characters.IsoZombie) o);
            }
            int n = list.size();
            if (n < 2) return;
            var entries = new Entry[n];
            for (int i = 0; i < n; i++) {
                var z = list.get(i);
                z.checkUpdateModelTextures();                    // the texture creator the build reads is made here, as the stock render would first
                var slot = z.legsSprite.modelSlot;
                entries[i] = new Entry(slot, slot.id, slot.model);
            }
            Throwable[] err = new Throwable[1];
            FrameBatch.run((n + CHAR_GROUP - 1) / CHAR_GROUP, k -> {
                for (int i = k * CHAR_GROUP; i < Math.min(n, k * CHAR_GROUP + CHAR_GROUP); i++) {
                    var slot = (zombie.core.skinnedmodel.ModelManager.ModelSlot) entries[i].slot;
                    try {
                        slot.model.updateLights();
                        var d = zombie.core.skinnedmodel.model.ModelSlotRenderData.alloc();
                        entries[i].data = d;
                        entries[i].bad = true;                       // until init has ended: then it is only released
                        d.initModel(slot);
                        d.init(slot);
                        entries[i].bad = false;
                    } catch (Throwable t) {
                        synchronized (err) { if (err[0] == null) err[0] = t; }
                    }
                }
            });
            for (Entry e : entries) {
                if (e.data == null) continue;
                boolean ok = BOOK.add(e);
                if (!ok) e.bad = true;
                if (ok && !e.bad) BOOK.lights(e.model);
                if (!ok) zombie.core.SpriteRenderer.instance.drawGeneric(leftover(e));
            }
            if (err[0] != null) throw err[0];
        } catch (Throwable t) {
            charBroken = true;
            Log.say("charDrawPrep: stopped, stock from the next frame (" + t + ")");
        }
    }

    /** The draw data prepared for the slot this pass, or null (the stock build runs). */
    public static zombie.core.skinnedmodel.model.ModelSlotRenderData prepared(zombie.core.skinnedmodel.ModelManager.ModelSlot slot) {
        try {
            return BOOK.empty() ? null : (zombie.core.skinnedmodel.model.ModelSlotRenderData) BOOK.take(slot, slot.id);
        } catch (Throwable t) {
            return null;
        }
    }

    /** ModelInstance.updateLights: true when a worker already made this frame's update. */
    public static boolean lightsDone(zombie.core.skinnedmodel.model.ModelInstance m) {
        try { return BOOK.lightsDone(m); } catch (Throwable t) { return false; }
    }

    /** The end of the pass: built data the draw never took goes through a draw command that only runs its post-render, so the slot and texture creator counts are given back in order. */
    public static void charFinish() {
        try {
            if (BOOK.empty()) return;
            for (Entry e : BOOK.finish()) {
                zombie.core.SpriteRenderer.instance.drawGeneric(leftover(e));
            }
        } catch (Throwable t) {
            BOOK.clear();
            charBroken = true;
            Log.say("charDrawPrep: stopped (" + t + ")");
        }
    }

    /** The draw command of a never-drawn build: the slot's render count is raised as GenericSpriteRenderState.drawModel would, because postRender lowers it. */
    private static Leftover leftover(Entry e) {
        var d = (zombie.core.skinnedmodel.model.ModelSlotRenderData) e.data;
        d.modelSlot.renderRefCount++;
        return new Leftover(d);
    }

    private static final class Leftover extends zombie.core.textures.TextureDraw.GenericDrawer {
        private final zombie.core.skinnedmodel.model.ModelSlotRenderData d;
        Leftover(zombie.core.skinnedmodel.model.ModelSlotRenderData d) { this.d = d; }
        @Override public void render() { }
        @Override public void postRender() { d.postRender(); }
    }

    // per-thread scratch for the square light interpolation and the model light update (stock keeps them in statics)
    private static final ThreadLocal<zombie.core.Color[]> COLS = ThreadLocal.withInitial(() -> {
        var a = new zombie.core.Color[7];
        for (int i = 0; i < 7; i++) a[i] = new zombie.core.Color();
        return a;
    });
    private static final ThreadLocal<zombie.core.textures.ColorInfo[]> INFOS = ThreadLocal.withInitial(() ->
        new zombie.core.textures.ColorInfo[] {new zombie.core.textures.ColorInfo(), new zombie.core.textures.ColorInfo()});

    public static zombie.core.Color[] cols() { return COLS.get(); }
    public static zombie.core.textures.ColorInfo[] infos() { return INFOS.get(); }

    static boolean charBrokenForTest() { return charBroken; }
}

package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import org.joml.Vector3f;
import zombie.ai.states.FakeDeadZombieState;
import zombie.iso.IsoMovingObject;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.core.textures.ColorInfo;
import zombie.core.opengl.RenderThread;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.textures.Texture;
import zombie.iso.Vector2;
import zombie.debug.DebugOptions;
import zombie.iso.*;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderShadows;
import zombie.iso.objects.ShadowParams;

/**
 * Game thread: who is a model, who is a picture, which pictures to update this frame.
 * Hard invariants against flicker (0 evictions, 0 foreign sprites, 0 hidings):
 * 1) Until a zombie has its OWN ready picture (s.ready), it always draws as the honest 3D model.
 * 2) Busy pages and slots are NEVER evicted; freed slots wait 5 frames (Page.retire).
 * 3) The one ZState.draw contract with Sched (d.draw is never rewritten around Bones/Act).
 * 4) Negative feedback on the re-bake budget (as frameMs grows, the budget shrinks).
 */
public final class Crowd {
    private Crowd() {}

    public static final pzbutter.Guard guard = new pzbutter.Guard("hordeRender");

    public static volatile int budget = 20, maxPages = 12;
    static final float TILE_MS = 1.4f;
    static final int MAXT = 48;
    public static volatile int impostors, models, updated;
    public static long gameNs;
    static final ArrayList<Page> pages = new ArrayList<>();
    private static boolean turn, first, thin; private static long now; static int due, lateDue, turned;
    static boolean first() { return first; }
    private static Object world; private static int sweep;
    private static IsoZombie[] cz = new IsoZombie[1024]; private static Slot[] cs = new Slot[1024]; private static int[] score = new int[1024]; private static int nc;
    private static final int[] dist = new int[512];
    private static final ColorInfo inf = new ColorInfo(); private static final Vector2 v2 = new Vector2(); private static final Vector3f fwd = new Vector3f();
    private static final ShadowParams sp = new ShadowParams(1, 1, 1);

    /** true - we drew the crowd, the game's method is not needed. */
    public static boolean renderMovingObjects(FBORenderCell cell) {
        if (!Sched.renderOn || IsoPlayer.numPlayers > 1 || cell.renderDebugChunkState || CrowdDrawer.broken || !healthy()) {
            if (!pages.isEmpty() && ++idle > 600) free();
            return false;
        }
        idle = 0;
        long t0 = System.nanoTime(); CrowdDrawer d = CrowdDrawer.alloc(); boolean sent = false;
        cell.renderTranslucentOnly = true; cur = null; Lazy.open = true;
        try {
            begin();
            Texture st = FBORenderShadows.getInstance().dropShadow;
            if (st != null && st.isReady()) { d.shTex = st; cur = d; }
            for (IsoMovingObject o : IsoWorld.instance.getCell().getObjectList())
                try { one(cell, o, d); } catch (Throwable t) { guard.fail(t); }
            finish(d); sent = true;
        } catch (Throwable t) {
            fail("renderMovingObjects", t);
            if (!sent) CrowdDrawer.drop(d);
        }
        cur = null; Lazy.flush(); cell.renderTranslucentOnly = false; zombie.core.SpriteRenderer.instance.renderQueued();
        gameNs += System.nanoTime() - t0;
        return true;
    }

    private static volatile long pause;
    private static long lastFail;

    static synchronized void fail(String where, Throwable t) {
        long n = System.nanoTime();
        if (n - lastFail > 60_000_000_000L) guard.rearm();
        lastFail = n;
        guard.fail(t);
        pause = System.nanoTime() + 2_000_000_000L;
        if (!guard.on) pzbutter.Log.say("horde render: repeated failures, the game draws the crowd again");
    }

    private static boolean healthy() {
        if (!guard.on) return false;
        if (pause == 0) return true;
        if (System.nanoTime() < pause) return false;
        pause = 0; reset();
        return true;
    }

    private static int idle;

    private static void free() {
        idle = 0;
        for (Page p : pages) { p.releaseAll(); CrowdDrawer.trash.add(p); }
        pzbutter.Log.say("horde render: " + pages.size() + " atlas pages released");
        pages.clear();
        RenderThread.queueInvokeOnRenderContext(() -> { try { CrowdDrawer.sweep(); } catch (Throwable t) { guard.fail(t); } });
    }

    public static void init() {
        guard.on = pzbutter.Settings.hordeArmed("hordeRender");
        pzbutter.WorldExit.join("hordeRender", () -> {
            if (!pages.isEmpty()) free();
            cur = null; world = null; starved = false;
            java.util.Arrays.fill(cz, null); java.util.Arrays.fill(cs, null); nc = nImp = 0;
        });
    }

    private static void reset() { for (Page p : pages) p.releaseAll(); }

    private static float depth(float x, float y, float z) { return depth0 - (x + y) * 0.0014433542f - z * 0.0028867084f; }
    private static float depth0;
    private static CrowdDrawer cur;

    public static boolean addShadow(FBORenderShadows me, float x, float y, float z, Vector3f f, float w, float fm, float bm,
                                    float r, float g, float b, float a, boolean animal) {
        CrowdDrawer d = cur;
        if (d == null) return false;
        a *= (r + g + b) * 0.22f; if (a <= 0.004f) return true;
        IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare((double) x, (double) y, (double) z);
        if (sq != null && sq.getSlopedSurfaceDirection() != null) return false;
        if (!animal) { w = Math.max(w, 0.65f); fm = Math.max(fm, 0.65f); bm = Math.max(bm, 0.65f); }
        float l = (float) Math.sqrt(f.x * f.x + f.y * f.y); if (l < 1e-4f) return true;
        float dep = depth(x, y, z) + (x + y < camX + camY ? -1.4e-4f : -1.5e-4f);
        d.shadow(x - camX, y - camY, z, dep, f.x / l, f.y / l, w, fm * l, bm * l, a);
        return true;
    }

    private static int pi; private static float camX, camY, jx, jy; private static int nImp, nMod; private static boolean shadows, sched; private static int fno;
    static final int FULL = 56;

    private static void begin() {
        fno = HordeCore.frame;
        Object w = IsoWorld.instance.getCell(); if (w != world) { world = w; reset(); }
        for (int i = 0; i < pages.size(); i++) pages.get(i).drainRetired(fno);
        pi = IsoCamera.frameState.playerIndex;
        camX = IsoCamera.frameState.camCharacterX; camY = IsoCamera.frameState.camCharacterY;
        float fx = (float) Math.floor(camX), fy = (float) Math.floor(camY);
        depth0 = IsoDepthHelper.getSquareDepthData((int) fx, (int) fy, fx, fy, 0).depthStart - depth(fx, fy, 0);
        PlayerCamera c = IsoCamera.cameras[pi]; jx = c.fixJigglyModelsSquareX; jy = c.fixJigglyModelsSquareY;
        // Zoom levels with hysteresis: no dithering on the 0.8 / 1.05 / 1.55 borders
        float zoom = Core.getInstance().getZoom(pi);
        int lv = level;
        if (zoom <= 0.72f) lv = 0;
        else if (zoom <= 0.98f) lv = lv == 0 && zoom <= 0.84f ? 0 : 1;
        else if (zoom <= 1.45f) lv = lv == 1 && zoom <= 1.12f ? 1 : 2;
        else lv = lv == 2 && zoom <= 1.62f ? 2 : 3;
        int need = Math.max(Sched.visible, Math.max(nImp, nc));
        while (lv < 3 && need > Page.cap(lv) * (maxPages / 2)) lv++;
        level = lv;
        if (starved) { starved = false; stuck = fno + 30; recycle(); }
        now = System.nanoTime();
        turn = pzbutter.Settings.flag("hordeTurn"); first = pzbutter.Settings.flag("hordeFirst"); thin = pzbutter.Settings.flag("hordeThin");
        Lazy.mdlOn = pzbutter.Settings.flag("hordeMdl");
        Lazy.thin(thin);
        Atlas.atlasOn = pzbutter.Settings.flag("hordeAtlas");
        float rawMs = lastNs == 0 ? 16.7f : Math.min(80f, (now - lastNs) / 1e6f); lastNs = now;
        frameMs += (rawMs - frameMs) * 0.08f;
        // Negative feedback on the picture budget: as frameMs grows (> 18 ms) there are FEWER re-bakes, not more
        float ms = TILE_MS;
        if (frameMs < 14.5f) ms += Math.min(1.5f, (14.5f - frameMs) * 0.3f);
        else if (frameMs > 18.0f) ms *= Math.max(0.35f, 16.5f / frameMs);
        budget = Math.max(6, Math.min(MAXT, (int) (ms * 1000f / Math.max(25f, CrowdDrawer.tileUs))));
        nc = nImp = nMod = 0;
        shadows = DebugOptions.instance.terrain.renderTiles.shadows.getValue();
        sched = Sched.schedOn;
        if (!sched) {
            int full = Math.min(Tune.full, level == 3 ? FULL / 2 : FULL), n = 0, k = 0;
            for (; k < 512; k++) { n += dist[k]; if (n > full) break; }
            nextFull2 = n > full ? k * k / 256f : Float.MAX_VALUE;
            java.util.Arrays.fill(dist, 0);
            if (nextFull2 < fullDist2 * 0.88f || nextFull2 > fullDist2 * 1.12f) fullDist2 = nextFull2;
        }
    }

    private static void one(FBORenderCell cell, IsoMovingObject o, CrowdDrawer d) {
        if (!(o instanceof IsoZombie zb) || o.getClass() != IsoZombie.class) { cell.renderMovingObject(o); return; }
        IsoGridSquare sq = zb.getCurrentSquare();
        if (sq == null || !zb.isOnScreen() || sq.getLightInfo(pi) == null || !cell.shouldRenderSquare(sq)) return;
        ZState z = ZState.of(zb);
        float x, y, zz;
        if (sched) { x = z.sx; y = z.sy; zz = z.sz; } else { x = zb.getX(); y = zb.getY(); zz = zb.getZ(); }
        int draw;
        if (sched) {
            // The one contract: trust Sched's decision
            draw = z.draw;
        } else {
            float dx = x - camX, dy = y - camY, d2 = dx * dx + dy * dy; z.dist2 = d2;
            dist[Math.min(511, (int) (Math.sqrt(d2) * 16))]++;
            // 3D <-> impostor hysteresis: 0.85..1.15 of fullDist2
            draw = pzbutter.LimbsCoord.owns(zb) ? ZState.MODEL : z.draw == ZState.IMPOSTOR ? (d2 > fullDist2 * 0.85f ? ZState.IMPOSTOR : ZState.MODEL)
                : (d2 > fullDist2 * 1.15f ? ZState.IMPOSTOR : ZState.MODEL);
            z.draw = draw;
        }
        if (zb.isAlphaAndTargetZero(pi)) return;
        Slot s = (Slot) z.r;
        if (s != null && (s.zombie != zb || s.z != z)) z.r = s = null;
        boolean ownReady = s != null && s.ready && !s.bad;
        // If Sched put a zombie off screen (say, on a sharp zoom's frame) but it already has its own ready picture - show it,
        // instead of dropping the crowd back to 3D models
        if (sched && draw == ZState.NONE && ownReady) draw = ZState.IMPOSTOR;
        // Without an active model: with its own ready picture and an impostor decision - draw it (no silhouette); else the honest game path
        if (!zb.hasActiveModel()) {
            if (draw == ZState.IMPOSTOR && ownReady && !zb.isHighlighted() && !zb.isBeingGrappled() && zb.vehicle4testCollision == null
                && !zb.isOnFire() && !zb.isOnFloor() && !zb.isProne() && !zb.isRagdollSimulationActive()
                && !zb.isCurrentState(FakeDeadZombieState.instance())) {
                quad(d, zb, z, s, sq, x, y, zz); s.seen = fno; return;
            }
            model(cell, zb); return;
        }
        if (draw != ZState.IMPOSTOR || zb.isHighlighted() || zb.isBeingGrappled() || zb.vehicle4testCollision != null || !simple(zb)) { model(cell, zb); return; }
        if (s != null && s.bad) { model(cell, zb); return; }
        s = settle(s, z);
        if (s != null && s.next != null) { quad(d, zb, z, s, sq, x, y, zz); s.seen = fno; return; }   // the old ready picture holds while the new one draws
        if (s != null && s.miss && s.ready) { s.miss = false; s.drawn = fno - 30; s.at = 0; }
        // With no ready picture of its own yet - queue the first bake, but draw the honest 3D model THIS frame
        boolean hasOwnReady = s != null && s.ready;
        if (hasOwnReady && fit(s) && sched && z.lastFrame <= s.drawn && !(turn && z.hz > 0)) { quad(d, zb, z, s, sq, x, y, zz); s.seen = fno; return; }
        int tsc = -1;
        if (hasOwnReady && turn && z.hz > 0 && fit(s) && sched) {
            tsc = due(zb, z, s);
            if (tsc == 0) { quad(d, zb, z, s, sq, x, y, zz); s.seen = fno; return; }
            due++;
        }
        if (nc == cz.length) {
            int n = nc * 2;
            cz = java.util.Arrays.copyOf(cz, n); cs = java.util.Arrays.copyOf(cs, n); score = java.util.Arrays.copyOf(score, n);
        }
        cz[nc] = zb; cs[nc] = hasOwnReady ? s : null;
        int sc;
        if (!hasOwnReady) sc = 255;
        else if (tsc > 0) sc = tsc;
        else {
            int age = fno - s.drawn;
            sc = (int) Math.min(254f, age * (2f + 900f / (z.dist2 + 60f)));
            if (!fit(s)) sc = Math.min(254, sc + 40);
        }
        score[nc++] = sc;
    }

    private static int due(IsoZombie zb, ZState z, Slot s) {
        float need = (now - s.at) * 1e-9f * z.hz; boolean pose = z.lastFrame > s.drawn; float a = 0;
        AnimationPlayer p = zb.getAnimationPlayer();
        if (p != null) { a = Math.abs(p.getRenderedAngle() - s.ang) % 6.2831855f; if (a > 3.1415927f) a = 6.2831855f - a; }
        boolean rot = a > (z.hz > 5 ? 0.3f : 0.45f); if (rot) turned++;
        if (!rot && (!pose || need < 0.75f)) return 0;
        return Math.max(1, Math.min(254, (int) ((need + (rot ? 1f + a : 0f)) * 50f)));
    }

    private static int stuck;

    private static boolean fit(Slot s) { return s.page.level == level || fno < stuck; }

    private static Slot settle(Slot s, ZState z) {
        if (s == null || s.next == null) return s;
        Slot n = s.next;
        if (n.gen != s.nextGen) { s.next = null; return s; }
        if (n.ready) { s.next = null; s.page.retire(s, fno); z.r = n; return n; }
        if (n.miss || n.bad || fno - n.drawn > 30) { s.next = null; n.page.retire(n, fno); }
        return s;
    }

    private static void model(FBORenderCell cell, IsoZombie zb) { nMod++; ZState.of(zb).modelAt = fno; cell.renderMovingObject(zb); }

    private static boolean simple(IsoZombie z) {
        return z.hasActiveModel() && z.legsSprite.modelSlot.model.object != null && z.hasAnimationPlayer() && z.getAnimationPlayer().isReady()
            && !z.isOnFire() && !z.isOutlineHighlight(pi) && z.getDoRender() && !z.isSpriteInvisible()
            && z.getVehicle() == null && (z.attachedAnimSprite == null || z.attachedAnimSprite.isEmpty()) && !z.isRagdollSimulationActive()
            && !z.isOnFloor() && !z.isProne() && z.getPrimaryHandItem() == null && z.getSecondaryHandItem() == null
            && !z.isCurrentState(FakeDeadZombieState.instance());
    }

    private static boolean ordered(Slot o) { return o != null && !o.ready && fno - o.drawn < 8; }

    private static void finish(CrowdDrawer d) {
        java.util.Arrays.fill(hist, 0);
        for (int i = 0; i < nc; i++) hist[score[i]]++;
        int left = budget, thr = 255, over = 0;
        for (int k = 254; k > 0; k--) { if (hist[k] > 0) { if (left <= 0) break; thr = k; over = left; left -= hist[k]; } }
        int atThr = over, news = Math.min(Math.max(8, budget), CrowdDrawer.newMax);
        boolean cam = IsoCamera.getCameraCharacter() != IsoPlayer.getInstance();
        int fthr = 64, fat = 0;
        if (first && hist[255] > 0) {
            int nf = 0; java.util.Arrays.fill(fh, 0);
            for (int i = 0; i < nc; i++) if (score[i] == 255) {
                ZState z = ZState.of(cz[i]);
                if (!ordered((Slot) z.r)) { fh[far(z)]++; nf++; }
            }
            if (nf > news) {
                int l = news;
                for (int k = 0; k < 64; k++) { if (fh[k] >= l) { fthr = k; fat = l; break; } l -= fh[k]; }
            }
        }
        FBORenderCell cell = FBORenderCell.instance; zombie.IndieGL.glDepthMask(true);   // queued: this is the game thread, a direct GL call here ends the game
        for (int i = 0; i < nc; i++) {
            IsoZombie zb = cz[i]; cz[i] = null; Slot s = cs[i]; cs[i] = null;
            ZState z = ZState.of(zb); int sc = score[i]; boolean upd;
            if (cam) zb.setAlphaAndTarget(1f);
            if (sc == 255) {
                // The zombie has NO ready picture of its own: order one if the budget and a slot allow, but draw the honest 3D model
                Slot o = (Slot) z.r;
                boolean skipOrder = ordered(o);
                if (!skipOrder && first) { int k = far(z); skipOrder = k > fthr || (k == fthr && fat-- <= 0); }
                if (!skipOrder && news-- > 0) {
                    Slot n = o != null && o.zombie == zb && o.page.level == level ? o : null;
                    if (n == null) {
                        n = take(level);
                        if (n != null) {
                            if (o != null && o.zombie == zb) o.page.retire(o, fno);
                            n.zombie = zb; n.z = z; n.drawn = 0; n.ready = false; z.r = n;
                        }
                    }
                    if (n != null) { n.seen = fno; tile(d, zb, n); }
                } else if (o != null && o.zombie == zb) o.seen = fno;
                // ALWAYS the honest 3D model until its own picture is ready (0 foreign lends, 0 hidden quads)
                model(cell, zb);
                continue;
            }
            // Here s != null && s.ready (its own ready picture exists)
            upd = sc > thr || (sc == thr && atThr-- > 0);
            if (upd) {
                if (!fit(s) && s == z.r) {
                    // A new zoom level is needed: order into s.next, still showing the ready s
                    Slot n = take(level);
                    if (n != null) { n.zombie = zb; n.z = z; n.ready = false; n.seen = fno; s.next = n; s.nextGen = n.gen; tile(d, zb, n); }
                    s.seen = fno; show(d, zb, z, s); continue;
                }
                tile(d, zb, s);
            } else if (turn) lateDue++;
            s.seen = fno; show(d, zb, z, s);
        }
        sweep(d);
        impostors = nImp; models = nMod; updated = d.jobs;
        d.submit();
    }

    private static void show(CrowdDrawer d, IsoZombie zb, ZState z, Slot s) {
        IsoGridSquare sq = zb.getCurrentSquare();
        if (sched) quad(d, zb, z, s, sq, z.sx, z.sy, z.sz);
        else quad(d, zb, z, s, sq, zb.getX(), zb.getY(), zb.getZ());
    }

    private static float frameMs = 16.7f; private static long lastNs;
    private static boolean starved;
    private static int far(ZState z) { return Math.min(63, (int) (Math.sqrt(z.dist2) * 1.5)); }
    private static float fullDist2 = 400, nextFull2 = 400; private static int level;
    private static final int[] hist = new int[256], fh = new int[64];

    /** Re-level ONLY a fully empty and settled (>10 frames) page of a foreign level. */
    private static void recycle() {
        int b = -1;
        for (int i = 0; i < pages.size(); i++) {
            Page p = pages.get(i);
            if (p.level != level && p.isFullyEmpty() && fno - p.emptySince > 10) { b = i; break; }
        }
        if (b < 0) return;
        Page o = pages.get(b);
        pages.set(b, new Page(level, o));
    }

    private static Slot take(int lv) {
        for (int i = 0; i < pages.size(); i++) {
            Page p = pages.get(i);
            if (p.level == lv) { Slot s = p.take(); if (s != null) return s; }
        }
        if (pages.size() < maxPages) { Page p = new Page(lv, null); pages.add(p); return p.take(); }
        starved = true;
        return null;
    }

    /** Slots of zombies gone from the frame (>120 frames) are freed late; fully empty pages after 1200 frames. */
    private static void sweep(CrowdDrawer d) {
        if (pages.isEmpty()) return;
        if (sweep >= pages.size()) sweep = 0;
        Page p = pages.get(sweep);
        if (p.nfree < p.count)
            for (Slot s : p.slots)
                if (s.zombie != null && (fno - s.seen > 120 || ZState.peek(s.zombie) != s.z
                    || s.z.r != s && !(s.z.r instanceof Slot o && o.next == s && o.nextGen == s.gen))) {
                    if (s.z.r == s) s.z.r = null;
                    p.retire(s, fno);
                }
        if (!p.isFullyEmpty()) p.emptySince = fno;
        else if (fno - p.emptySince > 1200) { pages.remove(sweep); CrowdDrawer.trash.add(p); return; }
        sweep++;
    }

    static final long THIN_NS = 250_000_000L;

    private static void tile(CrowdDrawer d, IsoZombie zb, Slot s) {
        zb.checkUpdateModelTextures();
        ModelManager.ModelSlot ms = zb.legsSprite.modelSlot; ModelInstance mi = ms.model;
        boolean old = thin && s.ready && s.litBy == mi && s.litGen == s.gen && now - s.litAt < THIN_NS && mi.playerData != null && mi.playerData[pi] != null;
        if (!old) { mi.updateLights(); s.litAt = now; s.litBy = mi; s.litGen = s.gen; }
        ModelInstance.PlayerData pd = mi.playerData[pi];
        float ar = Math.max(0.05f, pd.currentAmbient.x), ag = Math.max(0.05f, pd.currentAmbient.y), ab = Math.max(0.05f, pd.currentAmbient.z), l = 0.02f;
        if (!cellBlack(zb.getCurrentSquare()))
            for (int i = 0; i < 3; i++) {
                ModelInstance.EffectLight e = pd.effectLightsMain[i];
                if (e != null && e.radius > 0) l += Math.max(e.r, Math.max(e.g, e.b));
            }
        // A moderate boost in the dark (at most 3x instead of 8x - no flashes when the flashlight points)
        float m = Math.max(ar, Math.max(ag, ab)) * 1.2f + l, k = m < 0.5f ? Math.min(3.0f, 0.5f / m) : 1f;
        if (!old || s.z.hz > 10) {
            ShadowParams q = zb.calculateShadowParams(sp); s.w = q.w; s.fm = q.fm; s.bm = q.bm;
        }
        s.drawn = fno; s.at = now;
        AnimationPlayer ap = zb.getAnimationPlayer();
        s.ang = ap == null ? 0f : ap.getRenderedAngle(); s.dir = zb.getDir().ordinal();
        zb.shadowFm = s.fm; zb.shadowBm = s.bm;
        d.job(ms, s, ar, ag, ab, k, l);
    }

    private static boolean cellBlack(IsoGridSquare sq) { return FBORenderCell.instance.isBlackedOutBuildingSquare(sq); }

    private static void quad(CrowdDrawer d, IsoZombie zb, ZState z, Slot s, IsoGridSquare sq, float x, float y, float zz) {
        nImp++;
        float a = zb.getAlpha(pi);
        if (shadows) {
            float h = zb.getHeightAboveFloor();
            if (h <= 0.5f) {
                float sa = zb.isSkeleton() ? a * 0.5f : a;
                if (h > 0) sa *= 1f - h / 0.5f;
                if (sa > 0.004f) {
                    Vector2 av = zb.getAnimVector(v2); ColorInfo li = sq.lighting[pi].lightInfo();
                    if (d.shTex == null || sq.getSlopedSurfaceDirection() != null)
                        FBORenderShadows.getInstance().addShadow(x, y, zz - h, fwd.set(av.x, av.y, 0f), s.w, s.fm, s.bm, li.r, li.g, li.b, sa, false);
                    else {
                        sa *= (li.r + li.g + li.b) * 0.22f;
                        float f = (float) Math.sqrt(av.x * av.x + av.y * av.y), zs = zz - h;
                        if (sa > 0.004f && f > 1e-4f)
                            d.shadow(x - camX, y - camY, zs, depth(x, y, zs) + (x + y < camX + camY ? -1.4e-4f : -1.5e-4f),
                                av.x / f, av.y / f, Math.max(s.w, 0.65f), Math.max(s.fm, 0.65f) * f, Math.max(s.bm, 0.65f) * f, sa);
                    }
                }
            }
        }
        if (a < 0.01f) return;
        sq.interpolateLight(inf, x - sq.x, y - sq.y);
        float r = inf.r, g = inf.g, b = inf.b, f = 1f;
        if (cellBlack(sq)) { f = 1f - FBORenderCell.instance.getBlackedOutRoomFadeRatio(sq); r *= f; g *= f; b *= f; }
        float depth = depth(x + jx, y + jy, zz) - 1.0E-4f;
        d.quad(s, x - camX, y - camY, zz, depth, r, g, b, a, f);
    }

    /** The zombie's slot in the atlas (no direct field access: the rewrite adds it). */
    static boolean fieldOk(IsoZombie zb) { return ZState.peek(zb) != null; }
}

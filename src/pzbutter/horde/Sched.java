package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import java.util.Arrays;
import zombie.Lua.LuaEventManager;
import zombie.ai.State;
import zombie.ai.states.*;
import zombie.CollisionManager;
import zombie.GameTime;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.MovingObjectUpdateScheduler;
import zombie.MovingObjectUpdateSchedulerUpdateBucket;
import zombie.characters.*;
import zombie.characters.animals.IsoAnimal;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.math.PZMath;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.iso.*;
import zombie.iso.objects.IsoZombieGiblets;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.popman.NetworkZombieSimulator;
import zombie.VirtualZombieManager;
import zombie.vehicles.AttackVehicleState;
import zombie.vehicles.BaseVehicle;

/** Which zombies run this frame and where they are drawn. All on the game thread, without allocation. */
public final class Sched {
    private Sched() {}

    public static final pzbutter.Guard guard = new pzbutter.Guard("hordeSched");

    /** sched's own data about a zombie (ZState.s). */
    static final class S {
        zombie.characters.component.StateMachineComponent sm;
        zombie.characters.component.NetworkZombieComponent net;
        float ang = Float.NaN; int angF; int next, idx = -1, seen, moved, visAt;
        int losF = -99, mus, spotE; boolean losV, losR;
        int solF = -1; boolean sol;
        double t; float px, py, pz, ox, oy, oz, rx, ry, rz;
        boolean init, vis, sepd;
        float acc = Float.NaN, hx, hy;
        float v; float dx, dy, ddx;
        IsoGridSquare vq; int vc, vF = -99; boolean vCould, vCan;
    }

    static S s(ZState d) { Object o = d.s; if (o != null) return (S) o; S n = new S(); d.s = n; return n; }

    // ---- option bits (Switch.O mapped onto horde* keys; read into opt once per frame) ----
    static final int POSE = 1, GLIDE = 2, FAST = 4, SEE = 8, TOUCH = 16, PUSHES = 32, GIBS = 64, HZL = 128, SN = 256, SF = 512;

    // ---- frame state ----
    public static volatile boolean on, scan; static int now; static double clock; static float dt = 1; static float frameMs = 16;
    static IsoZombie[] due = new IsoZombie[1024]; static int dueN, ranN;
    static final int RING = 64; static final int[] load = new int[RING];
    static final int BINS = 512; static final int[] hAll = new int[BINS + 1], hVis = new int[BINS + 1];
    static long lastNs;
    static float lastZoom = -1f; static int zoomHold; static final float[] maxOffW = new float[4], maxOffH = new float[4];
    /** what the frame saw, for the other modules and the minute line */
    public static volatile int zombies, visible;

    /** A previous frame may have broken off with an exception before postupdate; without resetting idx those zombies would stand in the queue forever. */
    static void clear() {
        int c = 0;
        for (int i = 0; i < dueN; i++) {
            IsoZombie z = due[i]; due[i] = null;
            if (z != null) { ZState d = ZState.of(z); if (d != null && d.s instanceof S s) { s.idx = -1; c++; } }
        }
        dueN = 0;
        if (c > 0 && lost++ < 5) pzbutter.Log.say("horde sched: the last frame broke off, " + c + " stayed in the queue, returned");
    }

    static int lost;

    public static void init() {
        guard.on = pzbutter.Settings.hordeArmed("hordeSched");
        pzbutter.WorldExit.join("hordeSched", () -> { on = false; scan = false; clear(); restore(); Fast.drop(); lsRef = null; lsN = 0; lastZoom = -1f; zoomHold = 0; Arrays.fill(maxOffW, 0); Arrays.fill(maxOffH, 0); Fast.drop(); nobody(); });
    }

    /** Every part stands down and the borrowed values go back; nothing to do when all are down already. */
    static void off() {
        if (!(on || scan || schedOn || renderOn || animOn || perfOn)) return;
        on = scan = schedOn = renderOn = animOn = perfOn = bloodOn = packOn = false;
        Fast.fastOn = false;
        clear(); restore();
    }

    /** The frame's entry: gates, budgets, the scan, the plan. */
    public static void start(Object m) {
        on = false; scan = false; now = HordeCore.frame; clear(); restore();
        if (GameServer.server) return;
        gates();
        long n = System.nanoTime(); float ms = (n - lastNs) / 1e6f; lastNs = n;
        if (ms > 0 && ms < 1000) frameMs += (ms - frameMs) * 0.1f;
        GameTime g = GameTime.instance; dt = Math.max(1e-4f, g.multiplier * g.fpsMultiplier); clock += dt;
        IsoCell cell = IsoWorld.instance.currentCell; if (cell == null) return;
        ArrayList<IsoZombie> l = cell.getZombieList(); zombies = l.size();
        scan = schedOn || renderOn || animOn;
        if (!scan) { visible = 0; return; }
        if ((schedOn || animOn) && zombie.debug.DebugOptions.instance.threadAnimation.getValue()) {
            // sched and anim are built for the game thread: Threading.Animation would run the same work twice
            schedOn = renderOn = animOn = false; on = scan = false;
            pzbutter.Log.say("horde: Threading.Animation is enabled; the crowd scheduler stays off");
        }
        on = schedOn && l.size() > Tune.crowd;
        Tune.frame(frameMs);
        if (on) try { bodies(cell); } catch (Throwable t) { guard.fail(t); on = false; }
        pzbutter.ViewpointCoord.culling(true);
        try { scan(l); } catch (Throwable t) { guard.fail(t); on = false; scan = false; }
        finally { pzbutter.ViewpointCoord.culling(false); }
    }

    /** True while the horde crowd scheduler is active on this frame. */
    public static boolean hordeActive() { return on; }

    public static volatile boolean schedOn, renderOn, animOn, perfOn, bloodOn, packOn; static int opt;

    static void gates() {
        schedOn = guard.on && pzbutter.Settings.hordeArmed("hordeSched");
        renderOn = Crowd.guard.on && pzbutter.Settings.hordeArmed("hordeRender");
        animOn = Bones.guard.on && pzbutter.Settings.hordeArmed("hordeAnim");
        if (animOn) Bones.live = true;
        perfOn = Events.guard.on && pzbutter.Settings.hordeArmed("hordePerf");
        bloodOn = pzbutter.Settings.flag("hordeBlood");
        packOn = bloodOn && pzbutter.Settings.flag("hordePack");
        Tab.refresh();
        int o = 0;
        if (pzbutter.Settings.flag("hordePose")) o |= POSE;
        if (pzbutter.Settings.flag("hordeGlide")) o |= GLIDE;
        if (pzbutter.Settings.flag("hordeFast")) o |= FAST;
        if (pzbutter.Settings.flag("hordeSee")) o |= SEE;
        if (pzbutter.Settings.flag("hordeTouch")) o |= TOUCH;
        if (pzbutter.Settings.flag("hordePush")) o |= PUSHES;
        if (pzbutter.Settings.flag("hordeGibs")) o |= GIBS;
        if (pzbutter.Settings.flag("hordeHzLow")) o |= HZL;
        if (pzbutter.Settings.flag("hordeNear")) o |= SN;
        if (pzbutter.Settings.flag("hordeFar")) o |= SF;
        if (o != opt) HordeCore.epoch++;
        opt = o;
        Fast.fastOn = (schedOn || perfOn || animOn) && (o & FAST) != 0;
    }

    /** Pose rates per second: the first 100, up to the 350th, the rest. */
    static final float[] HZ = {15, 10, 5}, LOW = {12, 8, 4};   // LOW with hordeHzLow

    /** The update period of a visible zombie with NEGATIVE feedback: as load (Tune.load > 1) grows the period STRETCHES. */
    static int posePeriod(float baseHz, int rv, int seed) {
        float effHz = Math.max(2.5f, baseHz / Tune.load);
        int minP = rv < 80 ? 2 : rv < 220 ? 3 : 4;
        float p = 60f / effHz;   // tied to the nominal 60 Hz, not to a stretched frameMs
        int b = Math.max(minP, (int) p);
        return b + ((seed * 0x9E3779B9 >>> 16) < (p - b) * 65536f ? 1 : 0);
    }

    private static short[] scanBins = new short[512];
    private static final float[] scanOffW = new float[4], scanOffH = new float[4];

    static int bin(float d2) { int b = (int) (Math.sqrt(d2) * 4); return b < BINS ? b : BINS; }

    static void scan(ArrayList<IsoZombie> l) {
        int n = l.size(); if (due.length < n + 64) due = new IsoZombie[n * 2];
        if (scanBins.length < n) scanBins = new short[Math.max(n, scanBins.length * 2)];
        short[] bins = scanBins;
        IsoPlayer[] pl = IsoPlayer.players; int np = IsoPlayer.numPlayers;
        Arrays.fill(hAll, 0); Arrays.fill(hVis, 0); int vis = 0;
        Core core = Core.getInstance();
        float curZoom = core.getZoom(0);
        if (lastZoom > 0 && Math.abs(curZoom - lastZoom) > 1e-3f) zoomHold = 4;
        else if (zoomHold > 0) zoomHold--;
        lastZoom = curZoom;
        for (int p = 0; p < np && p < 4; p++) {
            float ow = core.getOffscreenWidth(p), oh = core.getOffscreenHeight(p);
            if (zoomHold == 0) { maxOffW[p] = ow; maxOffH[p] = oh; }
            else { if (ow > maxOffW[p]) maxOffW[p] = ow; if (oh > maxOffH[p]) maxOffH[p] = oh; }
            scanOffW[p] = (zoomHold > 0 ? maxOffW[p] : ow) + 160f;
            scanOffH[p] = (zoomHold > 0 ? maxOffH[p] : oh) + 160f;
        }
        for (int i = 0; i < n; i++) {
            IsoZombie z = l.get(i); ZState d = ZState.of(z); S s = s(d);
            float best = 1e9f; boolean scr = false, seen = false; float x = z.x, y = z.y, zz = z.z;
            for (int p = 0; p < np; p++) {
                IsoPlayer pp = pl[p]; if (pp == null) continue;
                float a = x - pp.x, b = y - pp.y, c = (zz - pp.z) * 3, q = a * a + b * b + c * c;
                if (q < best) best = q;
                if (seen || z.current == null) continue;
                // After a zoom change getScreenProperX/Y are still last frame's coordinates: the window stays wide so visible
                // zombies are not dropped to Z.NONE and their models not torn down
                boolean inScr;
                if (zoomHold > 0 && q < 1600f) inScr = true;
                else {
                    float sx = z.getScreenProperX(p), sy = z.getScreenProperY(p);
                    float wMax = p < 4 ? scanOffW[p] : core.getOffscreenWidth(p) + 160f;
                    float hMax = p < 4 ? scanOffH[p] : core.getOffscreenHeight(p) + 160f;
                    inScr = sx >= -160f && sy >= -160f && sx <= wMax && sy <= hMax;
                }
                if (!inScr) continue;
                scr = true;
                if (z.getAlpha(p) != 0 && z.legsSprite.def.alpha != 0 || z.current.isCouldSee(p) || z.couldSeeHeadSquare(pp)) seen = true;
            }
            d.dist2 = best; d.onScreen = scr; s.vis = seen; if (seen) s.visAt = now;
            int b = bin(best); bins[i] = (short) b; hAll[b]++; if (seen) { hVis[b]++; vis++; }
        }
        visible = vis;
        int a = 0, v = 0;
        for (int b = 0; b <= BINS; b++) { int c = hAll[b]; hAll[b] = a; a += c; c = hVis[b]; hVis[b] = v; v += c; }
        // The one draw contract between Sched, Anim and render/Crowd (with hysteresis)
        float zoom = core.getZoom(0);
        int zFull = zoom > 1.55f ? 36 : zoom > 1.05f ? 56 : 72;
        int full = Math.min(Tune.full, zFull), keep = full + Math.max(12, full / 4);
        boolean rend = renderOn; int near = Tune.near;
        int soft = (int) Tune.max; float want = 0;
        boolean pose = on && (opt & POSE) != 0; float[] hz = (opt & HZL) != 0 ? LOW : HZ;
        for (int i = 0; i < n; i++) {
            IsoZombie z = l.get(i); ZState d = ZState.of(z); S s = (S) d.s;
            int b = bins[i]; int rank = hAll[b]++; int rv = s.vis ? hVis[b]++ : hVis[BINS]; d.rank = rank;
            int w = why(z, d); boolean f = w > 0 && w < 11; d.forced = f;   // a model past the limit: in hands, on fire, grappled, highlighted, close, striking
            d.draw = !d.onScreen ? ZState.NONE
                : !rend || rv < full || (d.draw == ZState.MODEL && rv < keep) || (w > 0 && (w <= 8 || rv < full * 2)) ? ZState.MODEL
                : ZState.IMPOSTOR;
            int cp = 99;
            if (pose && s.vis && d.onScreen) {
                float bh = hz[rv < 100 ? 0 : rv < 350 ? 1 : 2];
                d.hz = Math.max(2.5f, bh / Tune.load);
                cp = posePeriod(bh, rv, z.getID() * 31 + d.lastFrame);
            } else d.hz = 0;
            if (!on) { d.period = 1; continue; }   // the rest add() fills in by the game's own decision
            int p = (f || rank < near) ? 1 : (cp < 99 ? table(s, cp) : period(z, d, s, rank));
            int last = d.lastFrame;
            if (s.seen != now - 1 || last == 0) {
                s.init = false; d.lastFrame = last = now - 1;
                s.next = now + (p == 1 ? 0 : z.getID() % p); s.t = clock - dt;
                if (s.next > now) load[s.next & RING - 1]++;
            } else if (last + p < s.next) { load[s.next & RING - 1]--; s.next = last + p; if (s.next > now) load[s.next & RING - 1]++; }
            s.seen = now; d.period = p; want += 1f / p;
            boolean go = (p == 1) || (now >= s.next);
            // The hard budget soft (pose cannot bypass it): anti-starvation only after max(p*3, 24) frames
            if (go && p > 1) {
                int starveLim = Math.max(p * 3, 24);
                if (soft <= 0 && (now - last) < starveLim) go = false;
                else soft--;
            }
            d.due = go;
        }
        load[now & RING - 1] = 0;
        float k = want / Math.max(1f, Tune.max);
        stretch *= k > 1.1f ? 1.1f : k < 0.95f ? 0.95f : k;
        float top = Tune.far ? 4f : 6f; stretch = stretch < 1 ? 1 : stretch > top ? top : stretch;
    }

    /** How much the periods of non-near zombies are stretched so a frame runs at most Tune.max runs at any view and FPS. */
    static float stretch = 1;

    /** Why a zombie cannot be run less often (1..10); 11 - less often is fine, but draw the real model. */
    static int why(IsoZombie z, ZState d) {
        if (z.vehicle4testCollision != null || pzbutter.LimbsCoord.owns(z)) return 1;   // a body of Real Limbs moves with its physics every frame
        if (z.getPrimaryHandItem() != null) return 2;
        if (z.isOnFire()) return 3;
        if (z.isBeingGrappled() || z.isReanimatedForGrappleOnly()) return 4;
        if (d.dist2 < 1.5f && d.rank < Tune.touch) return 5;   // closer than 1.2 squares - the only ones that can bite
        if (z.isHighlighted() || z.isOutlineHighlight()) return 6;
        State c = z.getCurrentState(); boolean at = c == AttackState.instance();
        if (c == AttackVehicleState.instance() || c == FakeDeadAttackState.instance()) return 7;
        if (at) { if (!(z.target instanceof IsoPlayer)) return 9; if (d.dist2 < 4 && d.rank < 120) return 8; }
        int q = z.getMinimumSimulationLevel().getFrameMod(); if (q == 1) return 10;
        // The game's minimum (1/2) is tuned to its 1/16 far away; here the step is time-limited too, so lunge and bump get 1/4, off screen 1/8
        boolean hit = c == ZombieHitReactionState.instance() || c == StaggerBackState.instance() || c == ZombieFallDownState.instance();
        if (q == 2 && (c == LungeState.instance() || c == BumpedState.instance() || at && d.rank >= 120)) q = d.onScreen ? 4 : 8;
        ((S) d.s).moved = q;
        return hit ? 11 : 0;
    }

    static int period(IsoZombie z, ZState d, S s, int rank) {
        int p; boolean far = Tune.far;
        if (s.vis) { p = rank < Tune.r2 ? 2 : rank < Tune.r4 ? 4 : !far || rank < Tune.r8 ? 8 : 16; }
        else if (far && d.onScreen && rank >= Tune.r4) { p = 16; }
        else if (d.onScreen) { p = 8; }
        else { p = d.dist2 < 1600 ? 8 : 16; }
        int min = s.moved; if (min < p) p = min;   // the zombie's state does not allow less often (attack, lunge, fall)
        float st = Math.max(stretch, Tune.load);
        if (st > 1.05f) p = Math.min(s.vis && !far ? 16 : 24, (int) (p * st + (z.getID() & 7) * 0.125f));
        float lim = st > 2.0f ? 0.95f : 0.75f;
        while (p > 2 && s.v * p > lim) p >>= 1;   // a fast zombie does not skip a square, but the period never becomes 1
        return p < 1 ? 1 : p;
    }

    /** A visible zombie: by the rate table with the square-skip guard, but not below 2 (unless forced). */
    static int table(S s, int p) { if (s.moved < p) p = s.moved; while (p > 2 && s.v * p > 0.75f) p >>= 1; return p < 2 ? 2 : p; }

    // ---- the game's scheduler ----

    /** null lets the game's own level answer. */
    public static UpdateSchedulerSimulationLevel level(Object m, Object o, float fps) {
        return on && o instanceof IsoZombie ? UpdateSchedulerSimulationLevel.FULL : null;
    }

    /** true - we take the zombie, the game's bucket does not. */
    public static boolean add(Object bb, Object o) {
        if (!scan || !(o instanceof IsoZombie z)) return false;
        ZState d = ZState.of(z);
        if (!on) {
            MovingObjectUpdateSchedulerUpdateBucket b = (MovingObjectUpdateSchedulerUpdateBucket) bb;
            d.period = b.frameMod;
            d.due = (int) MovingObjectUpdateScheduler.instance.frameCounter % b.frameMod == z.getID() % b.frameMod;
            if (d.due) d.lastFrame = now;
            S s = s(d); s.init = false; d.sx = z.x; d.sy = z.y; d.sz = z.z;
            return false;
        }
        S s = s(d);
        if (s.seen != now) {   // it is in the world but not in the zombie list
            if (s.seen != now - 1) { s.t = clock - dt; d.lastFrame = now - 1; }
            s.seen = now; d.due = true; d.period = 1; d.forced = true;
        }
        if (d.due && s.idx < 0) {
            if (dueN == due.length) due = Arrays.copyOf(due, dueN * 2);
            s.idx = dueN; due[dueN++] = z;
        }
        return true;
    }

    public static void removed(Object m, Object o) {
        if (o instanceof IsoZombie z) {
            ZState d = ZState.of(z);
            if (d != null && d.s instanceof S s && s.idx >= 0) { if (s.idx < dueN && due[s.idx] == z) due[s.idx] = null; s.idx = -1; }
        }
    }

    static float mult(S s) { float k = (float) ((clock - s.t) / dt); return k < 1 ? 1 : k > 32 ? 32 : k; }

    static final UpdateSchedulerSimulationLevel[] LV = UpdateSchedulerSimulationLevel.allValues();
    private static final UpdateSchedulerSimulationLevel[] LV_LUT = new UpdateSchedulerSimulationLevel[32];
    static {
        Arrays.fill(LV_LUT, UpdateSchedulerSimulationLevel.FULL);
        for (UpdateSchedulerSimulationLevel l : LV) {
            int fm = l.getFrameMod();
            if (fm > 0 && (fm & (fm - 1)) == 0) {
                int tz = Integer.numberOfTrailingZeros(fm);
                if (tz < LV_LUT.length) LV_LUT[tz] = l;
            }
        }
    }

    static UpdateSchedulerSimulationLevel lv(int p) {
        return p > 0 ? LV_LUT[31 - Integer.numberOfLeadingZeros(p)] : UpdateSchedulerSimulationLevel.FULL;
    }

    /** Our due list, once per frame, at the 1/2 bucket; the bucket's own objects (no zombies) run after it. */
    public static void update(Object bb, int frame) {
        MovingObjectUpdateSchedulerUpdateBucket b = (MovingObjectUpdateSchedulerUpdateBucket) bb;
        if (!on || b.frameMod != 2) return;
        GameTime g = GameTime.instance; float old = g.perObjectMultiplier;
        int step = 1000 / Math.max(1, PerformanceSettings.getLockFPS()); ranN = dueN;
        try {
            for (int i = 0; i < dueN; i++) {
                IsoZombie z = due[i];
                if (z == null || VirtualZombieManager.instance.isReused(z)) continue;
                try {
                    ZState d = ZState.of(z); S s = s(d); g.perObjectMultiplier = mult(s);
                    int k = now - d.lastFrame - 1;
                    if (k > 0) {
                        if (z.thumpTimer > 0) z.thumpTimer = Math.max(1, z.thumpTimer - k);
                        if (z.spotSoundDelay > 0) z.spotSoundDelay = Math.max(1, z.spotSoundDelay - k);
                        z.lastRemoteUpdate = (short) Math.min(30000, z.lastRemoteUpdate + k * step);
                    }
                    z.setCurrentSimulationLevel(lv(d.period)); z.preupdate(); z.frameStep(); z.update();
                } catch (Throwable t) { guard.fail(t); }
            }
        } finally { g.perObjectMultiplier = old; }
    }

    public static void postupdate(Object bb, int frame) {
        MovingObjectUpdateSchedulerUpdateBucket b = (MovingObjectUpdateSchedulerUpdateBucket) bb;
        if (b.frameMod != 2 || !scan || !on) return;
        GameTime g = GameTime.instance; float old = g.perObjectMultiplier;
        try {
            for (int i = 0; i < dueN; i++) {
                IsoZombie z = due[i]; if (z == null) continue;
                ZState d = ZState.of(z); S s = s(d); s.idx = -1; due[i] = null;
                if (VirtualZombieManager.instance.isReused(z)) continue;
                try {
                    g.perObjectMultiplier = mult(s);
                    int k = now - d.lastFrame; if (k > 1) z.timeSinceZombieAttack += k - 1;
                    float x = z.x, y = z.y; z.postupdate();
                    x -= z.x; y -= z.y;
                    float v = (float) Math.sqrt(x * x + y * y) / Math.max(1, k);
                    s.v = v > s.v ? v : s.v * 0.8f + v * 0.2f;
                } catch (Throwable t) { guard.fail(t); }
                plan(d, s);
            }
        } finally { g.perObjectMultiplier = old; }
        try { smooth(); } catch (Throwable t) { guard.fail(t); }
    }

    /** Gibs: the game twice per frame runs the full wall check and searches a square twice more. When nothing is ahead (one check of the game's own function) it moves directly; at a wall, a bump or the world's edge - the game's path. */
    public static boolean gib(Object oo) {
        if (!on || (opt & GIBS) == 0 || !(oo instanceof IsoPhysicsObject o) || o.getClass() != IsoZombieGiblets.class) return false;
        IsoGridSquare a = o.getCurrentSquare();
        if (a == null || o.isDestroyed() || o.getImpulsex() != 0 || o.getImpulsey() != 0) return false;
        float nx = o.getNextX(), ny = o.getNextY(), dx = nx - o.getX(), dy = ny - o.getY();
        if (!(dx * dx + dy * dy <= 1)) return false;
        IsoGridSquare b = o.getCell().getGridSquare(PZMath.fastfloor(nx), PZMath.fastfloor(ny), PZMath.fastfloor(o.getZ()));
        if (b == null) return false;
        if (o.isCollidable()) {
            IsoGridSquare c = b;
            if (b == a && (nx != o.getLastX() || ny != o.getLastY())) { c = o.getFeelerTile(0.5f); if (c == null) c = b; }
            if (c != a && a.testCollideAdjacent(o, c.x - a.x, c.y - a.y, c.z - a.z)) return false;
        }
        o.setCollidedThisFrame(false); o.setCollidedN(false); o.setCollidedS(false); o.setCollidedW(false); o.setCollidedE(false);
        o.setCollidedWithDoor(false); o.setCollidedObject(null);
        o.last = a; o.setX(nx); o.setY(ny); o.setCurrent(b); o.snapZToCurrentSquare(); o.setMovingSquare(b); o.square = b; o.setFirstUpdate(false);
        return true;
    }

    /** The next run: in the least loaded frame near the wanted one. */
    static void plan(ZState d, S s) {
        int p = d.period; d.lastFrame = now; s.t = clock;
        int best = now + p;
        if (p > 1) {
            int lo = p < 4 ? best : now + p - p / 4;
            int m = load[best & RING - 1] - 2;
            for (int f = best - 1; f >= lo; f--) if (load[f & RING - 1] < m) { m = load[f & RING - 1]; best = f; }
            load[best & RING - 1]++;
        }
        s.next = best;
    }

    // ---- smooth position ----
    static void smooth() {
        boolean glide = (opt & GLIDE) != 0;
        float jump = 0.12f * Math.max(1f, frameMs / 16.7f);
        ArrayList<IsoZombie> l = IsoWorld.instance.currentCell.getZombieList();
        for (int i = 0, n = l.size(); i < n; i++) {
            IsoZombie z = l.get(i); ZState d = ZState.of(z); S s = s(d);
            float x = z.x, y = z.y, h = z.z;
            if (!d.due && z.target instanceof IsoPlayer p) p.getStats().numChasingZombies++;   // the game counts them one per frame
            if (!s.init || !d.onScreen || Math.abs(h - d.sz) > 0.6f || Math.abs(x - d.sx) > 2 || Math.abs(y - d.sy) > 2) {
                d.sx = x; d.sy = y; d.sz = h; s.ox = s.oy = s.oz = 0; s.init = true;
            } else if (d.period == 1) {
                if (s.px == 1) { s.ox *= 0.88f; s.oy *= 0.88f; s.oz *= 0.88f; }
                else if (glide) { s.ox = (d.sx - x) * 0.88f; s.oy = (d.sy - y) * 0.88f; s.oz = (d.sz - h) * 0.88f; }   // a step gathered over rare runs arrives, not jumps
                else { s.ox = (d.sx - s.rx) * 0.88f; s.oy = (d.sy - s.ry) * 0.88f; s.oz = (d.sz - s.rz) * 0.88f; }
                if (glide && s.px == 1) {
                    float a = x - s.rx, b = y - s.ry;
                    if (a * a + b * b > jump * jump) { s.ox -= a * 0.88f; s.oy -= b * 0.88f; }   // a server correction or a shove
                }
                if (s.ox * s.ox + s.oy * s.oy + s.oz * s.oz < 1e-6f) s.ox = s.oy = s.oz = 0;
                d.sx = x + s.ox; d.sy = y + s.oy; d.sz = h + s.oz;
            } else {
                int r = s.next - now; float k = r <= 1 ? 1 : 1f / r;
                d.sx += (x - d.sx) * k; d.sy += (y - d.sy) * k; d.sz += (h - d.sz) * k;
            }
            s.px = d.period; s.rx = x; s.ry = y; s.rz = h;
        }
    }

    // ---- drawing at the smooth position: for the time of the world draw x,y,z stand in ----
    static IsoZombie[] sw = new IsoZombie[1024]; static float[] sv = new float[3072]; static int swN;
    static AnimationPlayer[] aw = new AnimationPlayer[1024]; static float[] av = new float[2048]; static int awN;

    static float wrap(float a) { while (a > 3.1415927f) a -= 6.2831855f; while (a < -3.1415927f) a += 6.2831855f; return a; }

    /** The angle, like the position, arrives at the computed one by the next run. */
    static void turn(ZState d, S s, AnimationPlayer p) {
        float a = p.angle; boolean gl = (opt & GLIDE) != 0;
        if (gl && d.period == 1 && now - s.angF <= 3 && !Float.isNaN(s.ang) && !Float.isNaN(a)) {
            if (s.angF != now) { s.angF = now; float f = wrap(a - s.ang); s.ang = Math.abs(f) > 0.3f ? wrap(s.ang + f * 0.3f) : a; }
        } else if (Float.isNaN(s.ang) || now - s.angF > 3 || d.period == 1 || Float.isNaN(a)) { s.ang = a; s.angF = now; return; }
        if (s.angF != now) {
            s.angF = now; int q = s.next - now; float df = wrap(a - s.ang);
            s.ang = q <= 1 || !gl && Math.abs(df) > 2.6f ? a : wrap(s.ang + df / q);
        }
        if (s.ang == a) return;
        if (awN == aw.length) { aw = Arrays.copyOf(aw, awN * 2); av = Arrays.copyOf(av, awN * 4); }
        aw[awN] = p; av[awN * 2] = a; av[awN * 2 + 1] = s.ang; awN++; p.angle = s.ang;
    }

    public static void renderBegin(Object cell) {
        if (!on) return;
        restore();
        ArrayList<IsoZombie> l = IsoWorld.instance.currentCell.getZombieList(); int n = l.size();
        if (sw.length < n) { sw = new IsoZombie[n * 2]; sv = new float[n * 6]; }
        for (int i = 0; i < n; i++) {
            IsoZombie z = l.get(i); ZState d = ZState.of(z);
            if (d == null || !d.onScreen || d.s == null || !((S) d.s).init) continue;
            if (z.hasAnimationPlayer() && z.getAnimationPlayer().isReady()) turn(d, (S) d.s, z.getAnimationPlayer());
            if (d.sx == z.x && d.sy == z.y && d.sz == z.z) continue;
            sw[swN] = z; sv[swN * 3] = z.x; sv[swN * 3 + 1] = z.y; sv[swN * 3 + 2] = z.z; swN++;
            z.x = d.sx; z.y = d.sy; z.z = d.sz;
        }
    }

    public static void renderEnd(Object cell) { restore(); }

    static void restore() {
        for (int i = 0; i < awN; i++) { if (aw[i].angle == av[i * 2 + 1]) aw[i].angle = av[i * 2]; aw[i] = null; }
        awN = 0;
        for (int i = 0; i < swN; i++) {
            IsoZombie z = sw[i]; sw[i] = null;
            ZState d = ZState.of(z);
            if (d != null) { if (z.x == d.sx) z.x = sv[i * 3]; if (z.y == d.sy) z.y = sv[i * 3 + 1]; if (z.z == d.sz) z.z = sv[i * 3 + 2]; }
            else { z.x = sv[i * 3]; z.y = sv[i * 3 + 1]; z.z = sv[i * 3 + 2]; }
        }
        swN = 0;
    }

    // ---- did the zombie notice the player: the check in the run's frame; the game's chance depends on the time step, so the step is the elapsed time ----

    /** The cheap not-due branch; the holder runs the game's own body with our time step when we answer null. */
    public static Boolean spot(IsoPlayer p, IsoMovingObject c) {
        if (!on || !(c instanceof IsoZombie z)) return null;
        ZState d = ZState.of(z);
        if (d == null || d.s == null || d.period == 1 && now - d.lastFrame <= 1) return null;
        if (d.due) return null;   // the holder runs the original under the multiplier, then scales the answer
        float q = c.DistTo(p);
        if (q < p.closestZombie && !c.isOnFloor()) p.closestZombie = q;
        return Boolean.TRUE;
    }

    /** The due branch: the game's own check runs with the zombie's own time step; NaN marks no stash. */
    static float spotOld = Float.NaN; static float spotK, spotA; static IsoZombie spotZ;

    public static boolean spotDue(IsoPlayer p, IsoMovingObject c) {
        if (!(c instanceof IsoZombie z)) return false;
        ZState d = ZState.of(z);
        if (d == null || d.s == null || !d.due) return false;
        GameTime g = GameTime.instance; S s = (S) d.s;
        spotOld = g.perObjectMultiplier; spotK = mult(s); spotA = z.targetSeenTime; spotZ = z;
        g.perObjectMultiplier = spotK;
        return true;
    }

    public static void spotExit(IsoPlayer p, IsoMovingObject c) {
        if (Float.isNaN(spotOld)) return;
        GameTime.instance.perObjectMultiplier = spotOld;
        IsoZombie z = spotZ; float a = spotA, k = spotK;
        spotOld = Float.NaN; spotZ = null;
        if (z.targetSeenTime > a) z.targetSeenTime = a + (z.targetSeenTime - a) * k;
    }

    // ---- what the player sees: the game checks everyone every frame; here those running now, the near ones, and the rest about every 60 ms ----
    static java.util.Stack<IsoMovingObject> lsRef; static int lsN, lsE;

    public static boolean los(IsoPlayer p) {
        if (!on || p.remote || p.playerIndex != 0 || p.getClass() != IsoPlayer.class || p.isSeeEveryone() || p.isAsleep() || p.getCurrentSquare() == null) return false;
        try { look(p); } catch (Throwable t) { guard.fail(t); }
        return true;
    }

    private static void look(IsoPlayer p) {
        Stats st = p.stats; p.spottedList.clear(); st.numVisibleZombies = 0;
        st.setLastNumberChasingZombies(st.numChasingZombies); st.numChasingZombies = 0;
        st.musicZombiesTargetingDistantNotMoving = st.musicZombiesTargetingNearbyNotMoving = st.musicZombiesTargetingDistantMoving = st.musicZombiesTargetingNearbyMoving = st.musicZombiesVisible = 0;
        p.numSurvivorsInVicinity = 0;
        if (p.lastSpotted != lsRef || p.lastSpotted.size() != lsN) {
            lsRef = p.lastSpotted; lsN = lsRef.size(); lsE++;
            for (int i = 0; i < lsN; i++) if (lsRef.get(i) instanceof IsoZombie z) s(ZState.of(z)).spotE = lsE;
        }
        IsoGridSquare ps = p.getCurrentSquare(); float lx = p.x, ly = p.y, lz = p.z;
        int vclose = 0, spotted = 0, every = Math.max(1, Math.min(8, (int) (60 / Math.max(1f, frameMs))));
        float range = p.getDetectionRange(), rangeSq = range * range;
        int light = LightingJNI.getUpdateCounter(0);
        boolean hide = zombie.network.ServerOptions.getInstance().hidePlayersBehindYou.getValue(), client = GameClient.client;
        for (IsoMovingObject o : p.getCell().getObjectList()) {
            if (!(o instanceof IsoZombie z) || z.isReanimatedForGrappleOnly() || z.isInvisible()) { vclose += other(p, o, ps, range, hide, client); continue; }
            IsoGridSquare q = z.getCurrentSquare(); if (q == null) continue;
            ZState d = ZState.of(z); S s = s(d);
            float dx = z.x - lx, dy = z.y - ly, d2 = dx * dx + dy * dy;
            boolean fresh = d.due || d2 < 9 || now - s.losF >= (d2 < 144 ? every : Math.max(5, every)) || s.losF > now || !s.losV && now - s.losF > 1 && sees(s, q, light, every).vCan;
            if (fresh) {
                s.losF = now;
                sees(s, q, light, every);
                boolean could = s.vCould || z.couldSeeHeadSquare(p), can = s.vCan || z.canSeeHeadSquare(p), was = s.losV; s.losV = false;
                if (d.period > 1 || !d.due) z.updateSeenVisibility(0);   // the game refreshes the sign only in the zombie's run; for rarely run ones it lagged
                if (!can && !(d2 < rangeSq && could)) { z.setTargetAlpha(0, 0); if (could) p.TestZombieSpotPlayer(z); }
                else {
                    p.TestZombieSpotPlayer(z);
                    if (z.isVisibleToPlayer[0]) {
                        s.losV = true; s.losR = d2 < 49 && !z.ghost && !z.isFakeDead() && q.getRoom() == ps.getRoom(); z.setTargetAlpha(0, 1);
                        int m = 0;
                        if (!z.isSceneCulled()) {
                            m = 1;
                            if (z.target == p) {
                                State c = z.getCurrentState(); boolean far = d2 >= 100f;
                                m = c == WalkTowardState.instance() || c == LungeState.instance() || c == PathFindState.instance() ? far ? 4 : 5 : far ? 2 : 3;
                            }
                        }
                        s.mus = m;
                        if (!was && !d.due && s.next > now + 1 && z.getAlpha(0) < 0.5f) { load[s.next & RING - 1]--; s.next = now + 1; load[s.next & RING - 1]++; }   // just appeared: fade in at once, not waiting for the queue
                    }
                }
            } else if (d2 < p.closestZombie * p.closestZombie && !z.isOnFloor()) p.closestZombie = (float) Math.sqrt(d2);
            if (s.losV) {
                p.lastSeenZombieTime = 0;
                if (s.losR && z.z >= lz - 1 && d2 < 49) { p.ticksSinceSeenZombie = 0; st.numVisibleZombies++; }
                if (d2 < 9) vclose++;
                switch (s.mus) {
                    case 0: break;
                    case 5: st.musicZombiesTargetingNearbyMoving++; st.musicZombiesVisible++; break;
                    case 4: st.musicZombiesTargetingDistantMoving++; st.musicZombiesVisible++; break;
                    case 3: st.musicZombiesTargetingNearbyNotMoving++; st.musicZombiesVisible++; break;
                    case 2: st.musicZombiesTargetingDistantNotMoving++; st.musicZombiesVisible++; break;
                    default: st.musicZombiesVisible++;
                }
                p.spottedList.add(z); spotted++;
                float md = st.numVisibleZombies > 4 ? 7 : 4;
                if (d2 < md * md && PZMath.fastfloor(z.z) == PZMath.fastfloor(lz)) {
                    if (!p.isGhostMode() && !client) { GameTime.instance.setMultiplier(1); zombie.ui.UIManager.getSpeedControls().SetCurrentGameSpeed(1); }
                    if (s.spotE != lsE) st.numVisibleZombies += 2;
                }
            }
            // the game fades a zombie in only in its run; between runs we step it ourselves by the same step, so neither the period nor the queue keeps it transparent
            if (s.losV && !d.due && z.getAlpha(0) < z.getTargetAlpha(0)) z.updateAlpha(0);
            if (d2 < 4 && z.getTargetAlpha(0) == 1) z.setAlpha(0, 1);
        }
        if (p.isAlive() && vclose > 0 && st.lastVeryCloseZombies == 0 && st.numVisibleZombies > 0 && st.lastNumVisibleZombies == 0 && p.timeSinceLastStab >= 600) {
            p.timeSinceLastStab = 0;
            long h = p.getEmitter().playSoundImpl("ZombieSurprisedPlayer", null);
            p.getEmitter().setVolume(h, Core.getInstance().getOptionJumpScareVolume() / 10f);
        }
        if (st.numVisibleZombies > 0) p.timeSinceLastStab = 0;
        if (p.timeSinceLastStab < 600) p.timeSinceLastStab += GameTime.getInstance().getThirtyFPSMultiplier();
        java.util.Stack<IsoMovingObject> a = p.spottedList, b = p.lastSpotted;
        for (int i = 0, n = a.size(); i < n; i++) {
            IsoMovingObject o = a.get(i);
            if (o instanceof IsoZombie z) {
                ZState d = ZState.of(z);
                if (d != null && d.s instanceof S s) { if (s.spotE != lsE) { s.spotE = lsE; b.add(z); } }
            } else if (!b.contains(o)) b.add(o);
        }
        if (p.clearSpottedTimer <= 0 && spotted == 0) { b.clear(); lsE++; p.clearSpottedTimer = 1000; } else p.clearSpottedTimer--;
        lsN = b.size(); st.lastNumVisibleZombies = st.numVisibleZombies; st.lastVeryCloseZombies = vclose;
    }

    /** A square's visibility changes only when the game accepted a new light answer (the counter grows on the player's turn too) or the zombie moved squares; asked anyway about every ~60 ms. */
    static S sees(S s, IsoGridSquare q, int light, int every) {
        if ((opt & SEE) != 0 && s.vq == q && s.vc == light && now - s.vF < every && now >= s.vF) return s;
        s.vq = q; s.vc = light; s.vF = now; s.vCould = q.isCouldSee(0); s.vCan = q.isCanSee(0);
        return s;
    }

    /** Everything but ordinary zombies: the game's order word for word. */
    static int other(IsoPlayer p, IsoMovingObject o, IsoGridSquare ps, float range, boolean hide, boolean client) {
        if (o instanceof IsoPhysicsObject || o instanceof BaseVehicle) return 0;
        if (o == p) { p.spottedList.add(o); return 0; }
        IsoGridSquare q = o.getCurrentSquare(); if (q == null) return 0;
        float dist = IsoUtils.DistanceTo(o.getX(), o.getY(), p.x, p.y); int vc = 0;
        IsoGameCharacter c = o instanceof IsoGameCharacter g ? g : null;
        IsoAnimal an = o instanceof IsoAnimal g ? g : null;
        IsoPlayer pl = an == null && o instanceof IsoPlayer g ? g : null;
        IsoZombie z = o instanceof IsoZombie g ? g : null;
        if (z != null && z.isReanimatedForGrappleOnly()) {
            IsoMovingObject by = z.getGrappledBy() instanceof IsoMovingObject g ? g : null;
            o.setAlphaAndTarget(by == null ? 1 : by.getTargetAlpha());
        } else if (client && c != null && c.isInvisible() && !p.getRole().hasCapability(Capability.SeesInvisiblePlayers)) c.setAlphaAndTarget(0, 0);
        else {
            boolean could = q.isCouldSee(0) || z != null && z.couldSeeHeadSquare(p), can = could;
            if (pl == null || hide) { if (client && pl != null && q.getCanSee(0)) can = true; else can = q.isCanSee(0) || z != null && z.canSeeHeadSquare(p); }
            if (!can && (!(dist < range) || !could)) { o.setTargetAlpha(0, an != null && p.getAttachedAnimals().contains(an) ? 1 : 0); if (could) p.TestZombieSpotPlayer(o); }
            else {
                p.TestZombieSpotPlayer(o);
                if (c == null) return 0;
                if (c.isVisibleToPlayer[0]) {
                    if (c instanceof IsoSurvivor) p.numSurvivorsInVicinity++;
                    if (z != null && dist < 3) vc = 1;
                    p.spottedList.add(c);
                    if (pl == null) c.setTargetAlpha(0, 1);
                    if (!client && pl != null) pl.setTargetAlpha(0, 1);
                }
            }
        }
        if (dist < 2 && o.getTargetAlpha(0) == 1) o.setAlpha(0, 1);
        return vc;
    }

    /** Voices: the game walks everyone every frame, and the voice list it takes apart once in 500 ms - a call about every ~150 ms is enough. */
    public static boolean vocals(IsoZombie z) { return on && (now + z.getID()) % Math.max(1, Math.min(16, (int) (150 / Math.max(1f, frameMs)))) != 0; }

    // ---- which models are alive ----
    public static boolean cull(IsoWorld w) {
        if (!on) return false;
        try { models(w); } catch (Throwable t) { guard.fail(t); }
        return true;
    }

    private static void models(IsoWorld w) {
        ArrayList<IsoZombie> l = w.currentCell.getZombieList();
        int max = renderOn ? 2000 : 510, c = 0;
        PerformanceSettings.animationSkip = 0;
        for (int i = 0, n = l.size(); i < n; i++) {
            IsoZombie z = l.get(i); ZState d = ZState.of(z); S s = s(d);
            boolean alive = z.current != null && z.getCurrentState() != FakeDeadZombieState.instance();
            boolean keepRecent = alive && (zoomHold > 0 || renderOn) && (now - s.visAt < 90) && d.rank < max;
            boolean with = (s.vis && alive) || keepRecent;
            if (with && visible > max && d.rank >= max) with = false;
            if (with) {
                if (z.ghost) continue;
                if (z.isSceneCulled() || !z.isAddedToModelManager()) {
                    if (!s.vis) continue;
                    var ms = z.legsSprite == null ? null : z.legsSprite.modelSlot;
                    if (ms != null && ms.remove) z.setSceneCulled(false);
                    else { if (mkN == mk.length) mk = Arrays.copyOf(mk, mkN * 2); mk[mkN++] = ((long) Math.max(0, d.forced ? d.rank - 64 : d.rank) << 32) | i; continue; }
                }
                if (z.legsSprite != null && z.legsSprite.modelSlot != null) {
                    ModelInstance m = z.legsSprite.modelSlot.model;
                    if (m.animPlayer != null) m.animPlayer.doBlending = d.rank < PerformanceSettings.numberZombiesBlended
                        && (!z.isAlphaAndTargetZero(0) || !z.isAlphaAndTargetZero(1) || !z.isAlphaAndTargetZero(2) || !z.isAlphaAndTargetZero(3));
                }
            } else {
                if (z.hasActiveModel()) z.setSceneCulled(true);
                if (z.hasAnimationPlayer()) z.getAnimationPlayer().doBlending = false;
            }
        }
        if (mkN > 0) make(l);
    }

    /** A new model is expensive (clothes, parts, bones): at most ~2 ms per frame, near ones first, next to the player up to 10 ms; the rest wait in the queue with no model. */
    static long[] mk = new long[256]; static int mkN;

    static void make(ArrayList<IsoZombie> l) {
        Arrays.sort(mk, 0, mkN);
        long t0 = System.nanoTime(), t = 0; int i = 0;
        for (; i < mkN; i++) {
            IsoZombie z = l.get((int) mk[i]);
            if (i > 0 && t > (ZState.of(z).dist2 < 9 ? 10_000_000L : 2_000_000L)) break;
            z.setSceneCulled(false);
            long e = System.nanoTime() - t0; t = e;
        }
        mkN = 0;
    }

    // ---- pushing apart ----

    /** The same the game does for zombies, but the push force is by elapsed time and without extra checks on every pair. */
    public static boolean separate(IsoMovingObject o) {
        if (!on || !(o instanceof IsoZombie z)) return false;
        try { apart(z); } catch (Throwable t) { guard.fail(t); }
        return true;
    }

    private static void apart(IsoZombie z) {
        float mul = GameTime.instance.perObjectMultiplier, pace = pace(), times = Math.min(mul, 16) * pace;
        S me = s(ZState.of(z)); boolean half = false;
        if (pace < 1 && (opt & PUSHES) != 0) {
            if (Float.isNaN(me.acc)) me.acc = (z.getID() & 3) * 0.25f;
            float acc = me.acc + times;
            // the push has not gathered yet: no neighbours are searched, only the last push's second half is finished, so movement goes every frame
            if (acc < 0.9f) {
                me.acc = acc;
                if (me.hx != 0 || me.hy != 0) { if (solid(z) && z.isPushableForSeparate()) { z.nx += me.hx; z.ny += me.hy; } me.hx = me.hy = 0; }
                if (me.sepd) z.getNetworkCharacterAI().wasSeparated = true;
                if (touches(z)) near(z, me, 0, false);
                return;
            }
            me.acc = 0; times = Math.min(acc, 16); half = mul * pace < 0.9f;
        }
        me.hx = me.hy = 0; me.sepd = false;
        float x0 = z.nx, y0 = z.ny;
        near(z, me, times, (opt & PUSHES) == 0 ? mul > 1 : times > 1.01f);
        if (half) { me.hx = (z.nx - x0) * 0.5f; me.hy = (z.ny - y0) * 0.5f; z.nx -= me.hx; z.ny -= me.hy; }
    }

    /** Players, animals and items that can be touched. The game reports a touch with them every frame: mutants knock down from it (OnCharacterCollide), and the pushed item gathers momentum. Only the pushes themselves run less often.
     * Zombie-with-zombie touches go together with the pushes: no subscriber needs them, in the game or on a server's mods. */
    static IsoMovingObject[] body = new IsoMovingObject[64]; static int bodyN;

    static void nobody() { Arrays.fill(body, null); bodyN = 0; }

    static void bodies(IsoCell c) {
        int k = 0;
        for (IsoMovingObject o : c.getObjectList()) if (!(o instanceof IsoZombie) && !(o instanceof BaseVehicle)) k = body(o, k);
        var l = c.getPushableObjectList();
        for (int i = 0, n = l.size(); i < n; i++) k = body(l.get(i), k);
        for (int i = k; i < bodyN; i++) body[i] = null;
        bodyN = k;
    }

    private static int body(IsoMovingObject o, int k) { if (k == body.length) body = Arrays.copyOf(body, k * 2); body[k] = o; return k + 1; }

    private static boolean touches(IsoZombie z) {
        if ((opt & TOUCH) == 0) return false;
        float x = z.nx, y = z.ny, w = z.width;
        for (int i = 0; i < bodyN; i++) {
            IsoMovingObject b = body[i];
            float dx = x - b.nx, dy = y - b.ny, r = w + b.width;
            if (dx * dx + dy * dy < r * r && Math.abs(z.z - b.z) <= 0.3f) return true;
        }
        return false;
    }

    private static void near(IsoZombie z, S me, float times, boolean more) {
        if (!solid(z) || !z.isPushableForSeparate()) return;
        IsoGridSquare cur = z.current;
        IsoGridSquare[] near = cur.getSurroundingSquares();
        int range = -1, mine = -1; float zh = z.z, reach = more ? 0.25f : 0; int c = 0; boolean sep = false;
        for (int i = 0; i <= 8; i++) {
            IsoGridSquare q = i == 8 ? cur : near[i];
            if (q == null) continue;
            ArrayList<IsoMovingObject> m = q.getMovingObjects(); int n = m.size();
            if (n == 0) continue;
            int open = q == cur ? 1 : -1;
            for (int j = 0; j < n && j < m.size(); j++) {
                IsoMovingObject b = m.get(j); if (b == z) continue;
                float w = z.width + b.width, dx = z.nx - b.nx, dy = z.ny - b.ny, l2 = dx * dx + dy * dy;
                if (l2 >= (w + reach) * (w + reach) || Math.abs(zh - b.z) > 0.3f) continue;
                boolean hit = l2 < w * w;
                IsoZombie bz = b instanceof IsoZombie g ? g : null;
                if (bz != null ? !solid(bz) : !b.isSolidForSeparate()) continue;
                if (open < 0) open = cur.isBlockedTo(q) ? 0 : 1;
                if (open == 0) break;
                if (bz == null && !(b instanceof IsoGameCharacter)) {
                    if (b instanceof BaseVehicle || !hit) continue;
                    CollisionManager.instance.AddContact(z, b); return;
                }
                if (range < 0) { range = z.distToNearestCamCharacter() < 60 ? 1 : 0; if (range == 0) return; }
                if (hit && !sep) { sep = me.sepd = true; z.getNetworkCharacterAI().wasSeparated = true; }
                boolean pushed;
                if (bz != null && bz.getGrappledBy() == null && z.getGrappledBy() == null) {   // who pushes does not matter, while neither falls from a hit: our own state is checked once
                    if (mine < 0) mine = z.getCurrentState() == ZombieHitReactionState.instance() && !z.collideWhileHit
                        || GameClient.client && !NetworkZombieSimulator.getInstance().isZombieSimulated(z.getOnlineID()) ? 0 : 1;
                    pushed = mine == 1 && (bz.collideWhileHit || bz.getCurrentState() != ZombieHitReactionState.instance());
                } else pushed = z.isPushedByForSeparate(b);
                if (pushed) {
                    if (hit) push(z, dx, dy, l2, w, 0.125f * Math.min(1, times));
                    if (more && c < 64) { nb[c * 3] = b.nx; nb[c * 3 + 1] = b.ny; nb[c++ * 3 + 2] = w; }
                }
                if (!hit) continue;
                if (bz == null || b.rerouteCollide != null) z.collideWith(b);
                else if (!z.ghost) LuaEventManager.triggerEvent("OnCharacterCollide", z, b);
            }
        }
        // Skipped frames - repeats of 1/8, as in the game: one big step from a dozen neighbours at once threw a zombie out of the crowd
        if (c > 0) for (float left = times - 1; left > 0.01f; left--) {
            float f = 0.125f * Math.min(1, left), x = z.nx, y = z.ny;
            for (int i = 0; i < c; i++) {
                float w = nb[i * 3 + 2], dx = z.nx - nb[i * 3], dy = z.ny - nb[i * 3 + 1], l2 = dx * dx + dy * dy;
                if (l2 < w * w) push(z, dx, dy, l2, w, f);
            }
            if (Math.abs(z.nx - x) + Math.abs(z.ny - y) < 1e-4f) break;
        }
    }

    /** The game pushes 1/8 per FRAME, so at 55 FPS the crowd spread 7 times faster than at 8: zombies behind the player walked out of earshot and the game hid them. Pushes per second are at most PUSH at any FPS; below PUSH frames - as in the game. 0 - always as in the game. */
    static final int PUSH = 30;

    static float pace() { return PUSH <= 0 ? 1 : Math.min(1, frameMs * PUSH / 1000); }

    static final float[] nb = new float[192];

    static void push(IsoZombie z, float dx, float dy, float l2, float w, float f) {
        float len = (float) Math.sqrt(l2);
        if (len > 1e-5f) { float k = (len - w) * f / len; z.nx -= dx * k; z.ny -= dy * k; }
    }

    static boolean solid(IsoZombie z) {
        S s = s(ZState.of(z));
        if (s.solF == now) return s.sol;
        s.solF = now;
        return s.sol = z.isSolidForSeparate();
    }
}

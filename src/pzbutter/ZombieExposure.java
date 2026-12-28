package pzbutter;

import zombie.GameTime;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.textures.ColorInfo;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;

/**
 * zombieSight (Plan 40): a zombie that stands exposed on a tile the game marks unseen is still seen. The answer goes into the game's own
 * IsoZombie.canSeeHeadSquare, so alpha, spotting, panic, music and jump scare stay the game's.
 */
public final class ZombieExposure {
    private ZombieExposure() {}

    /** {@code wall} is true also when either square is missing; its steps are always orthogonal. */
    interface Grid {
        boolean wall(int x, int y, int nx, int ny);
        boolean solid(int x, int y);
    }

    interface Seen {
        boolean at(int x, int y);
    }

    /** No wall edge on the way, and no solid tile before the target's own: one orthogonal step per tile boundary crossed. */
    static boolean clear(double x1, double y1, double x2, double y2, Grid g) {
        int x = (int) Math.floor(x1), y = (int) Math.floor(y1), tx = (int) Math.floor(x2), ty = (int) Math.floor(y2);
        int sx = tx > x ? 1 : -1, sy = ty > y ? 1 : -1;
        double dx = Math.abs(x2 - x1), dy = Math.abs(y2 - y1);
        // the line's parameter at the next x and y boundary; an axis whose tile already matches is never stepped again
        double ax = x == tx ? 0 : (sx > 0 ? x + 1 - x1 : x1 - x) / dx;
        double ay = y == ty ? 0 : (sy > 0 ? y + 1 - y1 : y1 - y) / dy;
        for (int n = Math.abs(tx - x) + Math.abs(ty - y); n > 0; n--) {
            int nx = x, ny = y;
            if (y == ty || x != tx && ax <= ay) {
                nx += sx;
                ax += 1 / dx;
            } else {
                ny += sy;
                ay += 1 / dy;
            }
            if (g.wall(x, y, nx, ny)) return false;
            x = nx;
            y = ny;
            if ((x != tx || y != ty) && g.solid(x, y)) return false;
        }
        return true;
    }

    /** One of the 8 neighbours is seen: light, view cone, blindfold and traits stay the game's decision. */
    static boolean nearSeen(int x, int y, Seen s) {
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++)
                if ((dx != 0 || dy != 0) && s.at(x + dx, y + dy)) return true;
        return false;
    }

    /** Checks the neighbour toward the player first so exposed zombies short-circuit in 1 lookup instead of scanning all 8. */
    static boolean nearSeenToward(int x, int y, int px, int py, Seen s) {
        int fx = Integer.compare(px, x), fy = Integer.compare(py, y);
        if ((fx != 0 || fy != 0) && s.at(x + fx, y + fy)) return true;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++)
                if ((dx != 0 || dy != 0) && (dx != fx || dy != fy) && s.at(x + dx, y + dy)) return true;
        return false;
    }

    /** Inside the view cone: (dx, dy) leads from the player to the zombie, (lx, ly) is the look direction (length 1), cone the game's -1 to 1 (1 = all round). */
    static boolean inCone(double lx, double ly, double dx, double dy, double cone) {
        return lx * dx + ly * dy >= -cone * Math.sqrt(dx * dx + dy * dy);
    }

    static boolean gate(boolean server, int dz, double distSq, double viewDist) {
        return !server && dz == 0 && distSq <= viewDist * viewDist;
    }

    /** The world around one question. One instance, game thread only: no allocation per call. */
    private static final class View implements Grid, Seen {
        IsoCell cell;
        int z, player;
        long frame;
        boolean counting;

        @Override public boolean at(int x, int y) {
            if (counting) tally(x, y, z, player);
            long f = frame;
            if (f == 0) return seen(x, y);
            long key = key(x, y, z, player);
            int slot = slot(key);
            if (cacheFrames[slot] == f && cacheKeys[slot] == key) return cacheSeen[slot];
            boolean b = seen(x, y);
            cacheFrames[slot] = f; cacheKeys[slot] = key; cacheSeen[slot] = b;
            return b;
        }

        private boolean seen(int x, int y) {
            IsoGridSquare s = cell.getGridSquare(x, y, z);
            return s != null && s.isCanSee(player);
        }

        @Override public boolean wall(int x, int y, int nx, int ny) {
            IsoGridSquare from = cell.getGridSquare(x, y, z);
            return from == null || cell.getGridSquare(nx, ny, z) == null
                || from.testVisionAdjacent(nx - x, ny - y, 0, false, false) == LosUtil.TestResults.Blocked;
        }

        @Override public boolean solid(int x, int y) {
            IsoGridSquare s = cell.getGridSquare(x, y, z);
            return s != null && (s.isSolid() || s.getTree() != null && s.getProperties().has(IsoFlagType.blocksight));
        }
    }

    private static final View view = new View();

    private static final java.lang.invoke.VarHandle CONE = Game.staticField(zombie.iso.LightingJNI.class, "visionConeLerp", float.class);
    private static final zombie.iso.Vector2 look = new zombie.iso.Vector2();
    private static double cone;
    private static long lookFrame;
    private static IsoPlayer lookPlayer;

    /** Look direction and cone as LightingJNI.updatePlayer hands them to the lighting, once per player and frame. */
    private static boolean inCone(IsoPlayer p, double dx, double dy) {
        if (CONE == null) return true;
        long f = FrameClock.frameStartNs;
        if (f == 0 || f != lookFrame || p != lookPlayer) {
            p.getLookVector(look);
            zombie.vehicles.BaseVehicle v = p.getVehicle();
            if (v != null && !p.isAiming() && !p.isLookingWhileInVehicle() && v.isDriver(p) && v.getCurrentSpeedKmHour() < -1.0F) look.rotate((float) Math.PI);
            cone = ((float) CONE.get() - 180.0) / 180.0;
            lookFrame = f;
            lookPlayer = p;
        }
        return inCone(look.x, look.y, dx, dy, cone);
    }

    static { WorldExit.join("zombieSight", () -> { view.cell = null; lookPlayer = null; }); }

    // ---- devVisCount (C-237): would a per-frame cache of the neighbour lookups hit? Counts only; the answers stay the game's. ----

    // ---- devVisCache (C-237 step 2): the same tile asked twice in one frame is answered from a small table. The game's own answer, kept for the frame. ----

    private static final int VIS_SLOTS = 4096;
    private static Boolean cacheOn;
    private static final long[] cacheKeys = new long[VIS_SLOTS], cacheFrames = new long[VIS_SLOTS];
    private static final boolean[] cacheSeen = new boolean[VIS_SLOTS];

    private static boolean visCache() {
        Boolean b = cacheOn;
        if (b == null) cacheOn = b = Settings.flag("devVisCache");
        return b;
    }

    static long key(int x, int y, int z, int player) {
        return ((((long) x << 20) ^ y) << 8 | (z & 7) << 2 | (player & 3)) + 1;
    }

    static int slot(long key) { return (int) ((key * 0x9E3779B97F4A7C15L) >>> 52); }

    private static Boolean visOn;
    private static final long[] visKeys = new long[VIS_SLOTS], visFrames = new long[VIS_SLOTS];
    static long visLookups, visRepeats, visCalls, visNextLogNs;

    private static boolean visCount() {
        Boolean b = visOn;
        if (b == null) visOn = b = Settings.flag("devVisCount");
        return b;
    }

    /** One neighbour lookup: a repeat when the same (tile, level, player) was already looked up this frame (slots collide, so repeats are a lower bound). */
    static void tally(int x, int y, int z, int player) {
        try {
            long key = key(x, y, z, player);
            int slot = slot(key);
            long frame = FrameClock.frameStartNs;
            visLookups++;
            if (visFrames[slot] == frame && visKeys[slot] == key) visRepeats++;
            else { visFrames[slot] = frame; visKeys[slot] = key; }
        } catch (Throwable t) { /* never throws */ }
    }

    private static void visReport() {
        long now = System.nanoTime();
        if (now < visNextLogNs) return;
        if (visNextLogNs != 0 && visLookups > 0)
            Log.say("devVisCount: " + visCalls + " exposed() calls, " + visLookups + " neighbour lookups, " + visRepeats + " repeated within the frame ("
                + (100 * visRepeats / visLookups) + " %: the most a per-frame cache could save), in the last minute");
        visNextLogNs = now + 60_000_000_000L;
        visCalls = visLookups = visRepeats = 0;
    }

    /** Cheapest first: only a zombie inside the view cone and beside a seen tile casts a ray. */
    static boolean exposed(IsoZombie z, IsoPlayer p) {
        if (!Threads.main()) return false;
        IsoGridSquare s = z.getCurrentSquare();
        if (s == null) return false;
        double dx = z.getX() - p.getX(), dy = z.getY() - p.getY();
        int level = s.getZ();
        if (!gate(zombie.network.GameServer.server, level - (int) Math.floor(p.getZ()), dx * dx + dy * dy, GameTime.getInstance().getViewDist())) return false;
        if (!inCone(p, dx, dy)) return false;
        view.cell = IsoWorld.instance.getCell();
        view.z = level;
        view.player = p.getPlayerNum();
        view.frame = FrameClock.frameStartNs;
        boolean vc = visCount();
        view.counting = vc;
        if (vc) { visCalls++; visReport(); }
        return nearSeenToward(s.getX(), s.getY(), (int) Math.floor(p.getX()), (int) Math.floor(p.getY()), view)
            && clear(p.getX(), p.getY(), z.getX(), z.getY(), view);
    }

    // ---- stairs: the floor above is not drawn while you stand on the lower level ----

    /** Where a stair step leads: north stairs climb toward -y, west stairs toward -x; 1 = the top step, 3 = the bottom one. */
    static int[] landing(int x, int y, boolean north, int stepsFromTop) {
        return north ? new int[] {x, y - stepsFromTop} : new int[] {x - stepsFromTop, y};
    }

    private static final IsoObjectType[] NORTH = {IsoObjectType.stairsTN, IsoObjectType.stairsMN, IsoObjectType.stairsBN};
    private static final IsoObjectType[] WEST = {IsoObjectType.stairsTW, IsoObjectType.stairsMW, IsoObjectType.stairsBW};
    private static ColorInfo white;
    private static int frames;

    /** Game thread, once per player per frame, after the level's objects: draws the zombies around the top of the stairs you are on. */
    static void stairs(int playerIndex) {
        IsoPlayer p = IsoPlayer.players[playerIndex];
        IsoGridSquare on = p == null ? null : p.getCurrentSquare();
        if (on == null) return;
        int[] top = null;
        for (int i = 0; i < 3 && top == null; i++) {
            if (on.has(NORTH[i])) top = landing(on.getX(), on.getY(), true, i + 1);
            else if (on.has(WEST[i])) top = landing(on.getX(), on.getY(), false, i + 1);
        }
        if (top == null) return;
        view.cell = IsoWorld.instance.getCell();
        view.z = on.getZ() + 1;
        view.player = playerIndex;
        if (playerIndex == 0) frames++;
        if (white == null) white = new ColorInfo(1, 1, 1, 1);
        java.util.ArrayList<IsoZombie> zombies = view.cell.getZombieList();
        for (int i = 0, n = zombies.size(); i < n; i++) {
            IsoZombie z = zombies.get(i);
            IsoGridSquare s = z.getCurrentSquare();
            if (s == null || s.getZ() != view.z) continue;
            double dx = z.getX() - (top[0] + 0.5), dy = z.getY() - (top[1] + 0.5);
            if (dx * dx + dy * dy > 36 || p.getDotWithForwardDirection(z.getX(), z.getY()) <= 0
                    || !clear(top[0] + 0.5, top[1] + 0.5, z.getX(), z.getY(), view)) continue;
            ColorInfo light = s.getLightInfo(playerIndex);
            // ponytail: no fade in or out; add one if the pop is noticeable
            z.setAlpha(playerIndex, Math.clamp(Math.max(light.r, Math.max(light.g, light.b)), 0f, 1f));
            z.render(0, 0, 0, white, false, false, null);
            if (frames % 30 == 0) p.TestZombieSpotPlayer(z);
        }
    }
}

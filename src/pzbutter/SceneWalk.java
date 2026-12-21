package pzbutter;


/**
 * Dev: the scene action that walks a route with the game's pathfinding.
 * Seamed so the tests (no game world) can feed path results.
 */
public final class SceneWalk implements SceneDriver.Action {
    public SceneWalk() { this.walker = new GameWalker(); }

    public SceneWalk(Walker walker) { this.walker = walker; }

    public enum Result { RUNNING, SUCCEEDED, FAILED }

    public interface Walker {
        void pathTo(int x, int y, int z);
        Result update();
        void cancel();
        boolean dead();
        double x(); // current player x, NaN when unavailable
        double y();
        /** Diagnostics for a failed path: the player's and the target's squares. */
        default String where(int x, int y, int z) { return ""; }
        /** Diagnostics for a stuck walk: what the player and its path are doing. */
        default String state() { return ""; }
    }

    static int next(int index, int size) {
        if (size <= 0) return 0;
        int n = index + 1;
        if (n >= size) n = 0;
        return n;
    }

    static final long STUCK_WINDOW_MS = 3_000;
    /** The pathfinder answers asynchronously; the first seconds of a leg are not movement time. */
    static final long STUCK_GRACE_MS = 10_000;

    /** Stuck: less than one tile moved over a window of STUCK_WINDOW_MS. */
    static boolean stuck(double movedTiles, long windowMs) {
        return windowMs >= STUCK_WINDOW_MS && movedTiles < 1.0;
    }

    public static int[][] parseRoute(String s) { return SceneDriver.parseRoute(s); }

    /** Longest single pathfinder request: far targets lie outside the loaded chunks and fail. */
    static final int HOP_TILES = 30;
    /** Path failures in a row that end the scene (one failure skips to the next waypoint). */
    static final int MAX_FAILS = 3;
    /** A walker that has not moved yet and is refused may stand before a pathfinder that has not got its chunks (a big save): ask again this often, this far apart. */
    static int SETTLE_TRIES = 8;   // not final: the test of a plain refusal sets it to 0
    static final long SETTLE_MS = 2500;

    /** An ended walk-to succeeded: at the target, or at least 2 tiles moved from where it began. */
    static boolean arrived(double x, double y, int tx, int ty, double fromX, double fromY) {
        return Math.hypot(x - (tx + 0.5), y - (ty + 0.5)) <= 1.5 || Math.hypot(x - fromX, y - fromY) >= 2.0;
    }

    /** The next request toward (tx,ty) from (px,py): the target itself, or a point maxTiles along the line. */
    static int[] hop(int px, int py, int tx, int ty, int maxTiles) {
        double d = Math.hypot(tx - px, ty - py);
        if (d <= maxTiles) return new int[] {tx, ty};
        double f = maxTiles / d;
        return new int[] {px + (int) Math.round((tx - px) * f), py + (int) Math.round((ty - py) * f)};
    }

    private final Walker walker;
    private int[][] route;
    private int originX, originY, originZ;
    private int index;
    private boolean hasRoute;
    private double stuckX = Double.NaN, stuckY;
    private long stuckMs = -1;
    private long legMs = -1; // when the current leg's pathTo was issued (-1: at the next frame)
    private boolean finalHop; // the request in flight ends at the waypoint itself
    private int lastX, lastY; // the request in flight
    private int fails;
    private int settleTries;
    private long retryAtMs = -1;   // a refused first leg is asked again at this time (-1: none pending)
    private int hopLen = HOP_TILES; // halves after a failed far request
    // the scene's proof of work, logged once at its end: tiles walked, 8x8 chunks the player stood in
    private double walked, seenX = Double.NaN, seenY;
    private final java.util.Set<Long> chunks = new java.util.HashSet<>();
    private boolean reported;

    private void track(double x, double y) {
        if (Double.isNaN(x)) return;
        if (!Double.isNaN(seenX)) walked += Math.hypot(x - seenX, y - seenY);
        seenX = x; seenY = y;
        chunks.add(((long) Math.floorDiv((int) Math.floor(x), 8) << 32) | (Math.floorDiv((int) Math.floor(y), 8) & 0xffffffffL));
    }

    String report() {
        return String.format(java.util.Locale.ROOT, "devScene walk: walked %.0f tiles, %d chunks entered", walked, chunks.size());
    }

    @Override
    public void start() {
        try {
            route = SceneDriver.parseRoute(Settings.text("devRoute"));
            if (route == null || route.length == 0) {
                Log.say("devScene walk: no devRoute, standing");
                hasRoute = false;
                return;
            }
            hasRoute = true;
            originX = originY = originZ = 0;
            int[] orig = SceneDriver.world.playerOrigin();
            if (orig != null) {
                originX = orig[0];
                originY = orig[1];
                originZ = orig[2];
            }
            index = 0;
            walked = 0; seenX = Double.NaN; chunks.clear(); reported = false;
            stuckX = Double.NaN;
            stuckMs = -1;
            legMs = -1;
            fails = 0;
            settleTries = 0;
            retryAtMs = -1;
            hopLen = HOP_TILES;
            request();
        } catch (Throwable t) { SceneDriver.guard.fail(t); }
    }

    @Override
    public void frame(long nowMs) {
        if (!hasRoute) return;
        try {
            track(walker.x(), walker.y());
            if (retryAtMs >= 0) { if (nowMs >= retryAtMs) { retryAtMs = -1; legMs = nowMs; stuckX = Double.NaN; request(); } return; }
            if (walker.dead()) { SceneDriver.end("player dead"); return; }
            Result r = walker.update();
            if (r == Result.SUCCEEDED || r == Result.FAILED) {
                if (r == Result.FAILED && !finalHop && hopLen > 4) {
                    hopLen /= 2;   // an obstacle or an unreachable square on the line: try closer first
                    legMs = nowMs;
                    stuckX = Double.NaN;
                    request();
                    return;
                }
                if (r == Result.FAILED && walked < 1 && settleTries < SETTLE_TRIES) {
                    settleTries++;
                    retryAtMs = nowMs + SETTLE_MS;
                    Log.say("devScene walk: refused before the first step, asking again in " + SETTLE_MS + " ms (" + settleTries + "/" + SETTLE_TRIES + ")");
                    return;
                }
                if (r == Result.FAILED) {
                    fails++;
                    System.out.println(String.format(java.util.Locale.ROOT, Log.PREFIX + "devScene walk: path failed at %.1f,%.1f to %d,%d, leg %d/%d to %d,%d (%d in a row)%s",
                        walker.x(), walker.y(), lastX, lastY, index + 1, route.length, originX + route[index][0], originY + route[index][1], fails,
                        walker.where(lastX, lastY, originZ) + SceneDriver.clock()));
                    if (fails >= MAX_FAILS) { SceneDriver.end("path failed"); return; }
                } else fails = 0;
                hopLen = HOP_TILES;
                if (finalHop || r == Result.FAILED) index = next(index, route.length);
                legMs = nowMs;
                stuckX = Double.NaN;
                request();
            }
            checkStuck(nowMs);
        } catch (Throwable t) { SceneDriver.guard.fail(t); }
    }

    private void request() {
        int tx = originX + route[index][0], ty = originY + route[index][1];
        double x = walker.x(), y = walker.y();
        int[] h = Double.isNaN(x) ? new int[] {tx, ty} : hop((int) Math.floor(x), (int) Math.floor(y), tx, ty, hopLen);
        finalHop = h[0] == tx && h[1] == ty;
        lastX = h[0]; lastY = h[1];
        walker.pathTo(h[0], h[1], originZ);
    }

    private void checkStuck(long nowMs) {
        double x = walker.x(), y = walker.y();
        if (legMs < 0) legMs = nowMs;
        if (nowMs - legMs < STUCK_GRACE_MS) return;
        if (Double.isNaN(stuckX)) { stuckX = x; stuckY = y; stuckMs = nowMs; return; }
        long gap = nowMs - stuckMs;
        if (gap < STUCK_WINDOW_MS) return;
        double moved = Math.hypot(x - stuckX, y - stuckY);
        if (stuck(moved, gap)) {
            System.out.println(String.format(java.util.Locale.ROOT, Log.PREFIX + "devScene walk: stuck at %.1f,%.1f, leg %d/%d to %d,%d, moved %.2f tiles in %d ms",
                x, y, index + 1, route.length, originX + route[index][0], originY + route[index][1], moved, gap)
                + walker.state() + walker.where(lastX, lastY, originZ));
            SceneDriver.end("stuck");
            return;
        }
        stuckX = x; stuckY = y; stuckMs = nowMs;
    }

    @Override
    public void stop() {
        if (hasRoute && !reported) { reported = true; Log.say(report()); }
        try { walker.cancel(); } catch (Throwable t) { SceneDriver.guard.fail(t); }
    }

    /**
     * The game's own walk-to: ISPathFindAction (the timed action click-to-walk uses), so the path is followed inside the
     * player's update. Calling PathFindBehavior2.update from a frame hook instead animates the walk without moving the
     * player (it walks on the spot until the pathfinder gives up).
     */
    private static final class GameWalker implements Walker {
        private int tx, ty;
        private double fromX, fromY;
        private long issuedMs;
        private boolean started;

        private static Object lua(String table, String fn, Object... args) {
            Object f = zombie.Lua.LuaManager.env.rawget(table == null ? fn : table);
            if (table != null) f = f instanceof se.krka.kahlua.vm.KahluaTable t ? t.rawget(fn) : null;
            if (f == null) throw new IllegalStateException((table == null ? "" : table + ".") + fn + " not found");
            Object[] r = zombie.Lua.LuaManager.caller.pcall(zombie.Lua.LuaManager.thread, f, args);
            if (r == null || r.length == 0 || !Boolean.TRUE.equals(r[0]))
                throw new IllegalStateException(fn + " failed: " + (r != null && r.length > 1 ? r[1] : "no result"));
            return r.length > 1 ? r[1] : null;
        }

        public void pathTo(int x, int y, int z) {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return;
                lua("ISTimedActionQueue", "clear", p);
                lua(null, "ISPathFindAction_pathToLocationF", x + 0.5, y + 0.5, (double) z);
                tx = x; ty = y; fromX = p.getX(); fromY = p.getY(); issuedMs = System.currentTimeMillis(); started = false;
            } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
        public Result update() {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return Result.FAILED;
                if (!p.getCharacterActions().isEmpty()) { started = true; return Result.RUNNING; }
                if (!started && System.currentTimeMillis() - issuedMs < 2_000) return Result.RUNNING; // queued, not begun yet
                // the action ended. The path stops where the reachable part ends (a fence, a closed building): any real
                // progress counts, and the next hop starts from there
                return arrived(p.getX(), p.getY(), tx, ty, fromX, fromY) ? Result.SUCCEEDED : Result.FAILED;
            } catch (Throwable t) { SceneDriver.guard.fail(t); return Result.FAILED; }
        }
        public void cancel() {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return;
                lua("ISTimedActionQueue", "clear", p);
            } catch (Throwable t) { SceneDriver.guard.fail(t); }
        }
        public boolean dead() {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return true;
                return p.isDead();
            } catch (Throwable t) { SceneDriver.guard.fail(t); return false; }
        }
        public String where(int x, int y, int z) {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return "";
                return "; player " + square(p.getCurrentSquare()) + "; target " + square(p.getCell().getGridSquare(x, y, z));
            } catch (Throwable t) { return "; where: " + t; }
        }
        public String state() {
            try {
                zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
                if (p == null) return "; no player";
                java.util.List<?> q = p.getCharacterActions();
                zombie.pathfind.PathFindBehavior2 pf = p.getPathFindBehavior2();
                zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
                return "; actions " + q.size() + (q.isEmpty() ? "" : " (first " + q.get(0).getClass().getSimpleName() + ")")
                    + "; state " + (p.getCurrentState() == null ? "none" : p.getCurrentState().getClass().getSimpleName())
                    + (p.getVehicle() != null ? "; in vehicle" : "") + (p.isAsleep() ? "; asleep" : "")
                    + (p.isSitOnGround() ? "; sitting" : "") + (p.isBlockMovement() ? "; movement blocked" : "")
                    + (p.isGhostMode() ? "; ghost" : "")
                    + "; path " + (pf == null ? "none" : (pf.isGoalLocation() ? "location " + pf.getTargetX() + "," + pf.getTargetY()
                        : pf.isGoalNone() ? "no goal" : "other goal") + (pf.getIsCancelled() ? ", cancelled" : ""))
                    + "; speed " + (sc == null ? "?" : sc.getCurrentGameSpeed()) + " x" + zombie.GameTime.instance.getMultiplier();
            } catch (Throwable t) { return "; state: " + t; }
        }
        private static String square(zombie.iso.IsoGridSquare q) {
            if (q == null) return "not loaded";
            zombie.iso.areas.IsoRoom r = q.getRoom();
            return (r == null ? "outside" : "room " + r.getName()) + (q.isFree(false) ? ", free" : ", not free")
                + (q.isSolid() ? ", solid" : "") + (q.TreatAsSolidFloor() ? "" : ", no floor");
        }
        public double x() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            return p == null ? Double.NaN : p.getX();
        }
        public double y() {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            return p == null ? Double.NaN : p.getY();
        }
    }
}

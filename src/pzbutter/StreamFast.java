package pzbutter;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Plan 31 phase D helpers (world streaming, world load). Pure functions; the rewrites that call them are in StreamRewrites. */
public final class StreamFast {
    private StreamFast() {}

    // ---- D4 chunkGridWidth, chunkGridFollowView ----

    /** The stock chunk grid width while a wider one is in use, else 0 (set by gridWidthNow). */
    static volatile int stockWidth;
    static final int MAX_GRID = 41;

    static final int MIN_GRID = 5;

    /**
     * The chunk grid width for the setting: "0" (or anything unreadable) keeps stock; a number N is used as N | 1 within 5..41, below stock
     * if asked; "auto" is the smallest odd width, never below stock, that covers the screen's diamond at the widest zoom. The screen spans
     * (W + 2H) * zoom / 128 tiles along a tile axis (B42 tiles are 128 x 64 px), and the player stands anywhere in the centre chunk, so the
     * grid reaches at least 4w - 4 tiles each way: w >= span / 8 + 1.
     */
    static int gridWidth(String setting, int stock, int screenW, int screenH, float maxZoom) {
        String s = setting == null ? "0" : setting.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.equals("auto")) {
            double span = (screenW + 2.0 * screenH) * Math.max(1.0f, maxZoom) / 128.0;
            int w = (int) Math.ceil(span / 8.0 + 1 - 1e-9) | 1;
            return Math.min(MAX_GRID, Math.max(stock, w));
        }
        int n;
        try { n = Integer.parseInt(s); } catch (NumberFormatException e) { return stock; }
        return n <= 0 ? stock : Math.min(MAX_GRID, Math.max(MIN_GRID, n | 1));
    }

    /** CalcChunkWidth's last step: the stock width replaced by the setting's. */
    public static int gridWidthNow(int stock) {
        try {
            if (zombie.network.GameClient.client) { stockWidth = 0; return stock; }   // not tested against a server yet
            zombie.core.Core c = zombie.core.Core.getInstance();
            int w = gridWidth(Settings.text("chunkGridWidth", "0"), stock, c.getScreenWidth(), c.getScreenHeight(), c.getMaxZoom());
            stockWidth = w > stock ? stock : 0;
            return w;
        } catch (Throwable t) {
            stockWidth = 0;
            return stock;
        }
    }

    /** Tiles the grid centre moves north and west on floor z: 3 per storey, none at or below 0, never more than the extra half width. */
    static int heightShiftTiles(int z, int gridWidth, int stockWidth) {
        if (z <= 0 || stockWidth <= 0 || gridWidth <= stockWidth) return 0;
        return Math.min(3 * z, (gridWidth - stockWidth) / 2 * 8);
    }

    /** ProcessChunkPos: the shift for the player's floor (single player only). */
    public static int followShift(int z) {
        try {
            if (zombie.network.GameClient.client || zombie.network.GameServer.server) return 0;
            return heightShiftTiles(z, zombie.iso.IsoChunkMap.chunkGridWidth, stockWidth);
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---- D9 voronoiFast ----

    /**
     * ZombieVoronoi.evaluateCellNoise's 32 x 32 samples, each sector's points drawn once (same seeding, same draws) and the smallest and second
     * smallest squared distance kept while scanning, instead of re-seeding nine sectors per sample and sorting boxed distances.
     * Index i + 32 * j holds x sample i, y sample j, as stock. null: a closest-selection or parameters this does not handle (stock runs).
     */
    public static double[] cellNoise(long seed, int points, Object closest, double scale, int cx, int cy) {
        int mode;
        if (!(closest instanceof Enum<?> e)) return null;
        switch (e.name()) {
            case "FIRST": mode = 0; break;
            case "SECOND": mode = 1; break;
            case "SECOND_MINUS_FIRST": mode = 2; break;
            default: return null;
        }
        if (points <= 0 || !(scale > 0) || Double.isInfinite(scale)) return null;
        double[] xs = new double[32], ys = new double[32];
        int lox = Integer.MAX_VALUE, hix = Integer.MIN_VALUE, loy = Integer.MAX_VALUE, hiy = Integer.MIN_VALUE;
        for (int i = 0; i < 32; i++) {
            xs[i] = (double) (i + cx * 32) / scale;
            ys[i] = (double) (i + cy * 32) / scale;
            if (Math.abs(xs[i]) > 1e8 || Math.abs(ys[i]) > 1e8) return null;
            int fx = (int) Math.floor(xs[i]), fy = (int) Math.floor(ys[i]);
            lox = Math.min(lox, fx - 1); hix = Math.max(hix, fx + 1); loy = Math.min(loy, fy - 1); hiy = Math.max(hiy, fy + 1);
        }
        int nx = hix - lox + 1, ny = hiy - loy + 1;
        if ((long) nx * ny > 4096) return null;   // a mod's tiny scale: stock
        double[] pts = new double[nx * ny * points * 2];
        java.util.Random rnd = new java.util.Random();
        for (int sx = lox; sx <= hix; sx++) for (int sy = loy; sy <= hiy; sy++) {
            rnd.setSeed((long) zombie.iso.worldgen.zombie.HashUtil.hash2D(seed, (long) sx, (long) sy));
            int base = ((sx - lox) * ny + (sy - loy)) * points * 2;
            for (int k = 0; k < points; k++) { pts[base + 2 * k] = rnd.nextDouble() + (double) sx; pts[base + 2 * k + 1] = rnd.nextDouble() + (double) sy; }
        }
        double[] out = new double[1024];
        for (int i = 0; i < 32; i++) for (int j = 0; j < 32; j++) {
            double x = xs[i], y = ys[j];
            int fx = (int) Math.floor(x), fy = (int) Math.floor(y);
            double m1 = Double.POSITIVE_INFINITY, m2 = Double.POSITIVE_INFINITY;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) {
                int base = ((fx + dx - lox) * ny + (fy + dy - loy)) * points * 2;
                for (int k = 0; k < points; k++) {
                    double ax = x - pts[base + 2 * k], ay = y - pts[base + 2 * k + 1];
                    double d = ax * ax + ay * ay;
                    if (d < m1) { m2 = m1; m1 = d; } else if (d < m2) m2 = d;
                }
            }
            out[i + j * 32] = mode == 0 ? m1 : mode == 1 ? m2 : m2 - m1;
        }
        return out;
    }

    // ---- D11 kidsRoomMemo ----

    private static final java.util.concurrent.atomic.AtomicReference<Thread> KIDS_OWNER = new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.IdentityHashMap<Object, Boolean> KIDS = new java.util.IdentityHashMap<>();
    private static int kidsDepth;   // owner thread only

    /** RBTrashed.randomizeBuilding starts: the first thread in owns the pass; another thread's pass runs stock. */
    public static void kidsBegin() {
        Thread t = Thread.currentThread();
        if (KIDS_OWNER.get() == t) kidsDepth++;
        else if (KIDS_OWNER.compareAndSet(null, t)) { KIDS.clear(); kidsDepth = 1; }
    }

    /** The pass ends (also on a throw): the memo is dropped with the outermost end. */
    public static void kidsEnd() {
        if (KIDS_OWNER.get() != Thread.currentThread() || kidsDepth == 0) return;
        if (--kidsDepth == 0) { KIDS.clear(); KIDS_OWNER.set(null); }
    }

    /** RoomDef.isKidsRoom in a pass: the stored answer (1 or 0), or -1 to run the stock scan and store its result. */
    public static int kidsAnswer(Object room) {
        if (KIDS_OWNER.get() != Thread.currentThread()) return -1;
        Boolean b = KIDS.get(room);
        return b == null ? -1 : b ? 1 : 0;
    }

    public static void kidsStore(Object room, boolean answer) {
        if (KIDS_OWNER.get() == Thread.currentThread()) KIDS.put(room, answer);
    }

    // ---- D10 zoneEdgePrefilter ----

    /** An edge whose box (grown by a tile) misses the segment's box cannot be hit: Zone's edge arithmetic is skipped for it. */
    public static boolean edgeOutside(float x0, float y0, float x1, float y1, float px, float py, float qx, float qy) {
        return Math.max(x0, x1) + 1.0f < Math.min(px, qx) || Math.min(x0, x1) - 1.0f > Math.max(px, qx)
            || Math.max(y0, y1) + 1.0f < Math.min(py, qy) || Math.min(y0, y1) - 1.0f > Math.max(py, qy);
    }

    // ---- D8 worldgenPatternCache ----

    private static final ConcurrentHashMap<String, Pattern> GLOBS = new ConcurrentHashMap<>();

    /** The stock rewrite of one glob (without a leading '!') into a regex. */
    static String regexOf(String glob) {
        return ("^" + glob).replace(".", "\\.").replace("*", ".*").replace("?", ".?");
    }

    /**
     * WorldGenUtils.canPlace(globs, floor): the last glob that matches decides; a leading '!' makes a match mean "no". Stock rewrites each glob
     * and compiles it on every call (String.matches); the compiled pattern is kept per glob string.
     */
    public static boolean canPlace(List<String> globs, String floor) {
        boolean result = false;
        for (String g : globs) {
            boolean positive = true;
            if (g.startsWith("!")) { positive = false; g = g.substring(1); }
            Pattern p = GLOBS.get(g);
            if (p == null) { p = Pattern.compile(regexOf(g)); GLOBS.put(g, p); }
            if (p.matcher(floor).matches()) result = positive;
        }
        return result;
    }
}

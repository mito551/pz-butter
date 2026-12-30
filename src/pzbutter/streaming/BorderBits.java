package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import zombie.iso.IsoGridSquare;

// TODO: Variant rounds (V-020)
/**
 * handoffBorderBits (Plan 33 E4 Beat): the collide, path and sight results of the pairs that cross a joining chunk's edge are computed
 * ahead on a worker.
 *
 * <p>The worker never sees a live square. Between frames the game thread copies, for each square around the edge of a chunk waiting to
 * join, the values the three calculations read: position, the property flags, the slope values, the stair bits and the floor answer
 * (42.22: 58 methods walked from the three calculations; no object list is among their reads). The worker builds stand-in squares
 * from the copies and runs the game's own calculations on them, with a lookup that knows only the pair's box (up to 2x2x2); a pair
 * whose calculation asks for anything else gets no result. At the join (IsoChunk.RecalcAllWithNeighbour) a result is used only when
 * every square of the box is still the same object and its values equal the copy. The game's propertiesDirty flag says nothing here:
 * the loader thread sets it on every square of a waiting chunk, and a loaded chunk keeps it on after recalculating (C-551).
 * Otherwise the game computes the pair. A box with a stair or slope square never gets a result: their helpers read neighbour links,
 * which the join rebuilds.
 *
 * <p>devBorderBitsCheck lets the game compute every pair and counts the ones whose result differs; it wins over the key.
 */
public final class BorderBits {
    private BorderBits() {}

    public static final Guard guard = new Guard("handoffBorderBits");
    public static final Guard check = new Guard("devBorderBitsCheck");

    static final String SQUARE = "zombie/iso/IsoGridSquare", CHUNK = "zombie/iso/IsoChunk";
    /** The grid: the chunk's 8x8 and one square around it. */
    static final int SIDE = 10, PLANE = SIDE * SIDE;
    private static final int KNOWN = 0x40, MAX_JOBS = 32, AHEAD = 6;

    /** One chunk's copies and results. The game thread fills the inputs, the worker the results; done publishes them. */
    static final class Job {
        final int ox, oy, z0, levels;      // world square of grid (0, 0); lowest copied level
        final Object[] real;               // identity only on the worker: never dereferenced there
        final long[] types, flags1, flags2;
        final int[] surface;               // surfaceFlags, slope direction + 1, slope min, slope max
        final boolean[] floor;
        final byte[] bits;                 // per square and direction: a to b collide/path/sight, b to a the same, KNOWN
        final byte[] state;                // join window: 0 not compared yet, 1 equals its copy, 2 does not
        final boolean[] fresh;             // join window: its values have been read anew from its objects
        volatile boolean done, cancelled;

        Job(int ox, int oy, int z0, int levels) {
            this.ox = ox; this.oy = oy; this.z0 = z0; this.levels = levels;
            int n = PLANE * levels;
            real = new Object[n];
            types = new long[n]; flags1 = new long[n]; flags2 = new long[n];
            surface = new int[n];
            floor = new boolean[n];
            bits = new byte[n * 27];
            state = new byte[n];
            fresh = new boolean[n];
        }

        /** Index of a world square in the grid, or -1. */
        int index(int x, int y, int z) {
            int gx = x - ox, gy = y - oy, gz = z - z0;
            if (gx < 0 || gx >= SIDE || gy < 0 || gy >= SIDE || gz < 0 || gz >= levels) return -1;
            return gx + SIDE * gy + PLANE * gz;
        }
    }

    /** The squares the calculations can reach from a pair across the edge: the rows just inside and just outside it. */
    static boolean copied(int gx, int gy) { return gx <= 1 || gx >= SIDE - 2 || gy <= 1 || gy >= SIDE - 2; }

    private static boolean inChunk(int gx, int gy) { return gx >= 1 && gx <= SIDE - 2 && gy >= 1 && gy <= SIDE - 2; }

    static int direction(int dx, int dy, int dz) { return dx + 1 + 3 * (dy + 1) + 9 * (dz + 1); }

    // ---- the game's squares ----

    private static final class H {
        static final VarHandle FLAGS1 = Game.field(zombie.core.properties.PropertyContainer.class, "spriteFlags1", long.class),
                FLAGS2 = Game.field(zombie.core.properties.PropertyContainer.class, "spriteFlags2", long.class),
                SURFACE = Game.field(zombie.core.properties.PropertyContainer.class, "surfaceFlags", byte.class),
                SLOPE = Game.field(zombie.core.properties.PropertyContainer.class, "slopedSurfaceDirection", zombie.iso.IsoDirections.class),
                MIN = Game.field(zombie.core.properties.PropertyContainer.class, "slopedSurfaceHeightMin", byte.class),
                MAX = Game.field(zombie.core.properties.PropertyContainer.class, "slopedSurfaceHeightMax", byte.class);
    }

    private static int surfaceOf(IsoGridSquare q) {
        var dir = q.getSlopedSurfaceDirection();   // makes the container work its surface values out, as the calculations would
        var p = q.getProperties();
        return ((byte) H.SURFACE.get(p) & 0xFF) | (dir == null ? 0 : dir.ordinal() + 1) << 8
                | ((byte) H.MIN.get(p) & 0xFF) << 16 | ((byte) H.MAX.get(p) & 0xFF) << 24;
    }

    /** What TreatAsSolidFloor answers, without filling its cache. */
    private static boolean floorOf(IsoGridSquare q) {
        return q.solidFloorCached ? q.solidFloor
                : q.getProperties().has(zombie.iso.SpriteDetails.IsoFlagType.solidfloor) || q.HasStairs() || q.hasSlopedSurface();
    }

    /** Game thread: copies one square's inputs into slot i. */
    static void read(Job j, int i, IsoGridSquare q) {
        j.real[i] = q;
        if (q == null) return;
        j.surface[i] = surfaceOf(q);
        j.types[i] = q.hasTypes;
        j.flags1[i] = (long) H.FLAGS1.get(q.getProperties());
        j.flags2[i] = (long) H.FLAGS2.get(q.getProperties());
        j.floor[i] = floorOf(q);
    }

    /** Game thread: the square now at slot i is the copied one and reads as copied. */
    static boolean same(Job j, int i, IsoGridSquare q) {
        if (q != j.real[i]) return false;
        if (q == null) return true;
        return q.hasTypes == j.types[i] && (long) H.FLAGS1.get(q.getProperties()) == j.flags1[i]
                && (long) H.FLAGS2.get(q.getProperties()) == j.flags2[i] && surfaceOf(q) == j.surface[i] && floorOf(q) == j.floor[i];
    }

    // ---- the worker ----

    static final class Shadows {
        static final sun.misc.Unsafe U;
        static final long NAV, PROPS;
        static {
            try {
                var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                U = (sun.misc.Unsafe) f.get(null);
                NAV = U.objectFieldOffset(IsoGridSquare.class.getDeclaredField("nav"));
                PROPS = U.objectFieldOffset(IsoGridSquare.class.getDeclaredField("properties"));
            } catch (Exception e) { throw new ExceptionInInitializerError(e); }
        }

        /** A square that no list, count or world knows of: no constructor runs, and only the copied values are set. */
        static IsoGridSquare make(Job j, int i) throws InstantiationException {
            var q = (IsoGridSquare) U.allocateInstance(IsoGridSquare.class);
            var p = (zombie.core.properties.PropertyContainer) U.allocateInstance(zombie.core.properties.PropertyContainer.class);
            H.FLAGS1.set(p, j.flags1[i]);
            H.FLAGS2.set(p, j.flags2[i]);
            int s = j.surface[i], dir = s >>> 8 & 0xFF;
            H.SURFACE.set(p, (byte) s);
            H.SLOPE.set(p, dir == 0 ? null : zombie.iso.IsoDirections.values()[dir - 1]);
            H.MIN.set(p, (byte) (s >>> 16));
            H.MAX.set(p, (byte) (s >>> 24));
            U.putObject(q, PROPS, p);
            U.putObject(q, NAV, new IsoGridSquare[8]);
            q.x = j.ox + i % SIDE;
            q.y = j.oy + i / SIDE % SIDE;
            q.z = j.z0 + i / PLANE;
            q.hasTypes = j.types[i];
            q.solidFloor = j.floor[i];
            q.solidFloorCached = true;
            return q;
        }
    }

    /**
     * A pair's squares: the corners of its box (up to 2x2x2) and the square below each of its two ends, which CalculateCollide
     * also looks up (42.22). k from 0 to 9; false when k repeats an earlier corner.
     */
    static boolean pairSquare(int k, int ax, int ay, int az, int bx, int by, int bz, int[] out) {
        if (k >= 8) {
            out[0] = k == 8 ? ax : bx; out[1] = k == 8 ? ay : by; out[2] = (k == 8 ? az : bz) - 1;
            return true;
        }
        if ((k & 1) != 0 && ax == bx || (k & 2) != 0 && ay == by || (k & 4) != 0 && az == bz) return false;
        out[0] = (k & 1) == 0 ? ax : bx; out[1] = (k & 2) == 0 ? ay : by; out[2] = (k & 4) == 0 ? az : bz;
        return true;
    }

    /** Answers only for one pair's squares; asking for anything else marks the pair as having no result. */
    private static final class Box implements IsoGridSquare.GetSquare {
        final Job j;
        final IsoGridSquare[] shadows;
        int ax, ay, az, bx, by, bz;
        boolean strayed;

        Box(Job j, IsoGridSquare[] shadows) { this.j = j; this.shadows = shadows; }

        @Override public IsoGridSquare getGridSquare(int x, int y, int z) {
            boolean corner = (x == ax || x == bx) && (y == ay || y == by) && (z == az || z == bz);
            boolean below = x == ax && y == ay && z == az - 1 || x == bx && y == by && z == bz - 1;
            if (!corner && !below) { strayed = true; return null; }
            int i = j.index(x, y, z);
            if (i < 0) { strayed = true; return null; }
            return shadows[i];
        }
    }

    /** Worker: every pair from a square on the chunk's edge to a square outside the chunk. */
    static void compute(Job j) throws InstantiationException {
        if (j.cancelled) return;
        int n = PLANE * j.levels;
        IsoGridSquare[] s = new IsoGridSquare[n];
        for (int i = 0; i < n; i++) {
            if (j.cancelled) return;
            if (j.real[i] != null) s[i] = Shadows.make(j, i);
        }
        boolean[] uneven = new boolean[n];
        for (int i = 0; i < n; i++) if (s[i] != null) uneven[i] = s[i].HasStairs() || s[i].hasSlopedSurface();
        Box box = new Box(j, s);
        int[] at = new int[3];   // reused across all pairs (zero per-pair int[3] allocs)
        for (int i = 0; i < n; i++) {
            if (j.cancelled) return;
            IsoGridSquare a = s[i];
            int gx = i % SIDE, gy = i / SIDE % SIDE;
            if (a == null || !inChunk(gx, gy) || (gx != 1 && gx != SIDE - 2 && gy != 1 && gy != SIDE - 2)) continue;
            for (int d = 0; d < 27; d++) {
                int dx = d % 3 - 1, dy = d / 3 % 3 - 1, dz = d / 9 - 1;
                if (inChunk(gx + dx, gy + dy)) continue;   // the join only pairs edge squares with the neighbouring chunks'
                int k = j.index(a.x + dx, a.y + dy, a.z + dz);
                if (k < 0 || s[k] == null || unevenBox(j, uneven, a, s[k], at)) continue;
                IsoGridSquare b = s[k];
                box.ax = a.x; box.ay = a.y; box.az = a.z; box.bx = b.x; box.by = b.y; box.bz = b.z;
                box.strayed = false;
                a.ReCalculateCollide(b, box);
                b.ReCalculateCollide(a, box);
                a.ReCalculatePathFind(b, box);
                b.ReCalculatePathFind(a, box);
                a.ReCalculateVisionBlocked(b, box);
                b.ReCalculateVisionBlocked(a, box);
                if (!box.strayed) j.bits[i * 27 + d] = (byte) (KNOWN | pack(a, b, d) | pack(b, a, 26 - d) << 3);
            }
        }
        if (!j.cancelled) j.done = true;
    }

    private static boolean unevenBox(Job j, boolean[] uneven, IsoGridSquare a, IsoGridSquare b, int[] at) {
        for (int k = 0; k < 10; k++) {
            if (!pairSquare(k, a.x, a.y, a.z, b.x, b.y, b.z, at)) continue;
            int i = j.index(at[0], at[1], at[2]);
            if (i >= 0 && uneven[i]) return true;
        }
        return false;
    }

    /** from's three bits for the direction d (bit order: collide, path, sight). */
    private static int pack(IsoGridSquare from, IsoGridSquare to, int d) {
        return (from.collideMatrix >> d & 1) | (from.pathMatrix >> d & 1) << 1 | (from.visionMatrix >> d & 1) << 2;
    }

    // ---- the game thread: copying ahead ----

    private static final IdentityHashMap<Object, Job> jobs = new IdentityHashMap<>();
    private static ExecutorService worker;
    private static Boolean ready;   // null = not looked yet
    static long prepared, used, computedByGame, noJob, checked, differ;

    static void init() {
        WorldExit.join("handoffBorderBits", () -> { jobs.clear(); owner = null; joining = null; current = null; pending = -1; }).holds(jobs::size);
        check.on = Settings.enabled && Settings.flag("devBorderBitsCheck");
        guard.on = !check.on && Settings.enabled && Settings.flag("handoffBorderBits");
    }

    private static boolean on() { return guard.on || check.on; }

    private static boolean ready() {
        Boolean r = ready;
        if (r != null) return r;
        boolean ok = false;
        try {
            for (String c : new String[] {SQUARE, CHUNK}) {
                Class.forName(c.replace('/', '.'), false, BorderBits.class.getClassLoader());   // loaded, so its rewrite has run
            }
            ok = FastTransform.applied.contains("handoffBorderBits|" + SQUARE) && FastTransform.applied.contains("handoffBorderBits|" + CHUNK);
        } catch (Throwable t) { ok = false; }
        if (!ok) Log.say("handoffBorderBits: the hooks did not apply; the game computes every pair");
        return ready = ok;
    }

    /** Game thread, after the chunk map's update: copies the squares around the next chunks waiting to join. */
    public static void prepare() {
        if (!on()) return;
        try {
            if (!Threads.main() || !ready() || ChunkSlack.QUEUE == null || zombie.iso.IsoWorld.instance == null) return;
            var cell = zombie.iso.IsoWorld.instance.currentCell;
            if (cell == null) return;
            var queue = (java.util.concurrent.ConcurrentLinkedQueue<?>) ChunkSlack.QUEUE.get(zombie.iso.IsoChunk.loadGridSquare);
            // Evict only stale chunks that left the queue (never wipe live/ready jobs waiting to join - C-551).
            if (jobs.size() >= MAX_JOBS) {
                var liveSet = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Object, Boolean>());
                for (Object q : queue) liveSet.add(q);
                var it = jobs.entrySet().iterator();
                while (it.hasNext()) {
                    var en = it.next();
                    if (!liveSet.contains(en.getKey())) { en.getValue().cancelled = true; it.remove(); }
                }
            }
            Iterator<?> waiting = queue.iterator();
            for (int seen = 0; seen < AHEAD && waiting.hasNext(); seen++) {
                if (!(waiting.next() instanceof zombie.iso.IsoChunk c) || c.squares == null) continue;
                Job old = jobs.get(c);
                if (old != null && old.ox == c.wx * 8 - 1 && old.oy == c.wy * 8 - 1) continue;
                if (old != null) old.cancelled = true;
                if (jobs.size() >= MAX_JOBS) break;   // queue full of live jobs; wait for joins instead of wiping ready ones
                Job j = new Job(c.wx * 8 - 1, c.wy * 8 - 1, c.getMinLevel() - 2, c.getMaxLevel() - c.getMinLevel() + 5);
                for (int i = 0; i < j.real.length; i++)
                    if (copied(i % SIDE, i / SIDE % SIDE)) read(j, i, live(c, cell, j, i));
                jobs.put(c, j);
                prepared++;
                executor().execute(() -> {
                    try { compute(j); }
                    catch (Throwable t) { (check.on ? check : guard).fail(t); }
                });
            }
        } catch (Throwable t) { fail(t); }
    }

    private static ExecutorService executor() {
        if (worker == null) worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = Threads.daemon(r, "PZButter-border-bits");
            return t;
        });
        return worker;
    }

    /** The live square at slot i: the chunk's own, or the world's around it. */
    private static IsoGridSquare live(zombie.iso.IsoChunk c, zombie.iso.IsoCell cell, Job j, int i) {
        int gx = i % SIDE, gy = i / SIDE % SIDE, z = j.z0 + i / PLANE;
        if (!inChunk(gx, gy)) return cell.getGridSquare(j.ox + gx, j.oy + gy, z);
        return z < c.getMinLevel() || z > c.getMaxLevel() ? null : c.getGridSquare(gx - 1, gy - 1, z);
    }

    // ---- the game thread: the join ----

    private static Thread owner;
    private static Object joining;
    private static Job current;
    private static int pending = -1;       // check mode: the result the game's pair is compared with
    private static int described;

    public static void enter(Object chunk) {
        if (!on()) return;
        try {
            if (owner != null || !Threads.main() || !(chunk instanceof zombie.iso.IsoChunk c)) return;
            Job j = jobs.get(chunk);
            if (j == null || !j.done || j.ox != c.wx * 8 - 1 || j.oy != c.wy * 8 - 1) { noJob++; return; }
            java.util.Arrays.fill(j.state, (byte) 0);
            java.util.Arrays.fill(j.fresh, false);
            owner = Thread.currentThread();
            joining = chunk;
            current = j;
        } catch (Throwable t) { fail(t); }
    }

    public static void exit(Object chunk) {
        if (!on()) return;
        try {
            if (Threads.main()) jobs.remove(chunk);
        } catch (Throwable t) { fail(t); }
        if (joining == chunk) { owner = null; joining = null; current = null; pending = -1; }
    }

    /** At RecalcProperties' start: the square must be compared again. */
    public static void recalculated(Object square) {
        if (owner == null || owner != Thread.currentThread()) return;
        try {
            var q = (IsoGridSquare) square;
            int i = current.index(q.x, q.y, q.z);
            if (i >= 0) current.state[i] = 0;
        } catch (Throwable t) { fail(t); }
    }

    /** Before an edge pair's six calculations: true when their results have been stored from the worker's and they are to be skipped. */
    public static boolean begin(Object first, Object second) {
        if (owner == null || owner != Thread.currentThread()) return false;
        pending = -1;
        try {
            var a = (IsoGridSquare) first;
            var b = (IsoGridSquare) second;
            Job j = current;
            int i = j.index(a.x, a.y, a.z), k = j.index(b.x, b.y, b.z);
            int dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
            if (i < 0 || k < 0 || Math.abs(dx) > 1 || Math.abs(dy) > 1 || Math.abs(dz) > 1) return false;
            int d = direction(dx, dy, dz), bits = j.bits[i * 27 + d];
            if ((bits & KNOWN) == 0) {
                // Reverse direction lookup in case the first calculation in RecalcAllWithNeighbour is (outside, inside).
                int rev = j.bits[k * 27 + (26 - d)];
                if ((rev & KNOWN) != 0) bits = KNOWN | ((rev >>> 3) & 7) | ((rev & 7) << 3);
            }
            if ((bits & KNOWN) == 0 || j.real[i] != a || j.real[k] != b || !boxSame(j, a, b)) { computedByGame++; return false; }
            if (check.on) { pending = bits; return false; }
            a.collideMatrix = IsoGridSquare.setMatrixBit(a.collideMatrix, 1 + dx, 1 + dy, 1 + dz, (bits & 1) != 0);
            a.pathMatrix = IsoGridSquare.setMatrixBit(a.pathMatrix, 1 + dx, 1 + dy, 1 + dz, (bits & 2) != 0);
            a.visionMatrix = IsoGridSquare.setMatrixBit(a.visionMatrix, 1 + dx, 1 + dy, 1 + dz, (bits & 4) != 0);
            b.collideMatrix = IsoGridSquare.setMatrixBit(b.collideMatrix, 1 - dx, 1 - dy, 1 - dz, (bits & 8) != 0);
            b.pathMatrix = IsoGridSquare.setMatrixBit(b.pathMatrix, 1 - dx, 1 - dy, 1 - dz, (bits & 16) != 0);
            b.visionMatrix = IsoGridSquare.setMatrixBit(b.visionMatrix, 1 - dx, 1 - dy, 1 - dz, (bits & 32) != 0);
            used++;
            return true;
        } catch (Throwable t) { fail(t); return false; }   // a half-stored pair is computed again by the calls that now run
    }

    /** After the calculations, skipped or not. */
    public static void end(Object first, Object second) {
        if (pending < 0 || owner != Thread.currentThread()) return;
        int bits = pending;
        pending = -1;
        try {
            var a = (IsoGridSquare) first;
            var b = (IsoGridSquare) second;
            int d = direction(b.x - a.x, b.y - a.y, b.z - a.z);
            int game = KNOWN | pack(a, b, d) | pack(b, a, 26 - d) << 3;
            checked++;
            if (game != bits) {
                differ++;
                if (described++ < 10) Log.say("devBorderBitsCheck: results differ for " + a.x + "," + a.y + "," + a.z + " and "
                        + b.x + "," + b.y + "," + b.z + " (worker " + (bits & 63) + ", game " + (game & 63) + ")");
            }
        } catch (Throwable t) { fail(t); }
    }

    /** Every one of the pair's squares still reads as copied; each is compared once per window unless it is recalculated. */
    private static boolean boxSame(Job j, IsoGridSquare a, IsoGridSquare b) {
        var chunk = (zombie.iso.IsoChunk) joining;
        var cell = zombie.iso.IsoWorld.instance.currentCell;
        if (a.z == b.z && a.x != b.x && a.y != b.y) {
            int p = j.index(a.x, b.y, a.z), q = j.index(b.x, a.y, a.z);
            if (p < 0 || q < 0) return false;
            refresh(j, p, live(chunk, cell, j, p));
            refresh(j, q, live(chunk, cell, j, q));
        }
        for (int k = 0; k < 10; k++) {
            if (!pairSquare(k, a.x, a.y, a.z, b.x, b.y, b.z, SPOT)) continue;
            int i = j.index(SPOT[0], SPOT[1], SPOT[2]);
            if (i < 0) return false;
            if (j.state[i] == 0) j.state[i] = (byte) (same(j, i, live(chunk, cell, j, i)) ? 1 : 2);
            if (j.state[i] != 1) return false;
        }
        return true;
    }

    /**
     * The game reads the two squares between a diagonal pair anew from their objects before it uses them (C-556). A loaded chunk's squares
     * ask for that every time, so once per join; values that change here differ from the copy, and the game computes the pair.
     */
    static void refresh(Job j, int i, IsoGridSquare q) {
        if (q == null || j.fresh[i]) return;
        j.fresh[i] = true;
        q.RecalcPropertiesIfNeeded();
        j.state[i] = 0;
    }

    private static final int[] SPOT = new int[3];   // game thread

    private static void fail(Throwable t) {
        (check.on ? check : guard).fail(t);
        pending = -1;
    }

    static String line() {
        return (check.on ? "devBorderBitsCheck: " + checked + " edge pairs compared, " + differ + " differ"
                : "handoffBorderBits: " + used + " edge pairs from the worker") + ", " + computedByGame + " left to the game; "
                + prepared + " chunks copied ahead, " + noJob + " joined with no results ready";
    }

    static void reset() {
        jobs.clear();
        owner = null; joining = null; current = null; pending = -1;
        prepared = used = computedByGame = noJob = checked = differ = 0;
        described = 0;
    }

    // ---- the rewrites ----

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.BorderBits");
    private static final MethodTypeDesc PAIR_BEGIN = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object),
            PAIR_END = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_Object);

    /**
     * IsoChunk.RecalcAllWithNeighbour: its six calculation calls become "unless begin() said skip", begin() on the first call's two
     * squares, end() after the sixth. IsoGridSquare.RecalcProperties reports itself. Null unless the shape is as expected.
     */
    static byte[] rewrite(byte[] cf, ClassLoader loader) {
        var model = ClassFile.of().parse(cf);
        String name = model.thisClass().asInternalName();
        if (!name.equals(CHUNK) && !name.equals(SQUARE)) return pzbutter.Miss.because("BorderBits.rewrite: !name.equals(CHUNK) && !name.equals(SQUARE)");
        for (var mm : model.methods())
            if (mm.code().isPresent())
                for (var e : mm.code().get())
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/BorderBits")) return pzbutter.Miss.because("BorderBits.rewrite: e instanceof InvokeInstruction i && i.owner().asInternalName().equals(\"pzbutter/BorderBits");
        boolean[] done = new boolean[1];
        byte[] out = FastTransform.classFile(loader).transformClass(model, (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent()) {
                boolean pair = name.equals(CHUNK) && mm.methodName().equalsString("RecalcAllWithNeighbour")
                        && mm.methodType().stringValue().equals("(Lzombie/iso/IsoGridSquare;Lzombie/iso/IsoDirections;I)V") && sixCalls(mm.code().get());
                boolean props = name.equals(SQUARE) && mm.methodName().equalsString("RecalcProperties") && mm.methodType().stringValue().equals("()V");
                if (pair || props) {
                    cb.transformMethod(mm, (mb, el) -> {
                        if (!(el instanceof CodeModel code)) { mb.with(el); return; }
                        done[0] = true;
                        if (pair) mb.transformCode(code, new Skip());
                        else mb.transformCode(code, new CodeTransform() {
                            @Override public void atStart(CodeBuilder b) { b.aload(0).invokestatic(SELF, "recalculated", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)); }
                            @Override public void accept(CodeBuilder b, CodeElement ce) { b.with(ce); }
                        });
                    });
                    return;
                }
            }
            cb.with(e);
        });
        return done[0] ? out : null;
    }

    private static boolean calculation(CodeElement e) {
        if (!(e instanceof InvokeInstruction i) || !i.owner().asInternalName().equals(SQUARE) || !i.type().equalsString("(Lzombie/iso/IsoGridSquare;)V")) return false;
        String n = i.name().stringValue();
        return n.equals("ReCalculateCollide") || n.equals("ReCalculatePathFind") || n.equals("ReCalculateVisionBlocked");
    }

    private static boolean sixCalls(CodeModel code) {
        return code.elementStream().filter(BorderBits::calculation).count() == 6;
    }

    private static final class Skip implements CodeTransform {
        private int calls, skipped, a, b;

        @Override public void accept(CodeBuilder cb, CodeElement e) {
            if (!calculation(e)) { cb.with(e); return; }
            if (calls == 0) {   // the stack is [a, b]: keep both in locals for end(), and ask begin()
                a = cb.allocateLocal(TypeKind.REFERENCE);
                b = cb.allocateLocal(TypeKind.REFERENCE);
                skipped = cb.allocateLocal(TypeKind.BOOLEAN);
                cb.astore(b).astore(a);
                cb.aload(a).aload(b).invokestatic(SELF, "begin", PAIR_BEGIN).istore(skipped);
                cb.aload(a).aload(b);
            }
            var skip = cb.newLabel();
            var next = cb.newLabel();
            cb.iload(skipped).ifne(skip).with(e);
            cb.goto_(next).labelBinding(skip);
            cb.pop().pop();
            cb.labelBinding(next);
            if (++calls == 6) cb.aload(a).aload(b).invokestatic(SELF, "end", PAIR_END);
        }
    }
}

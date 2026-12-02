package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Phase K7, {@code separateParallel}: the zombie push-apart ({@code IsoMovingObject.separate}) scans the nine squares around a zombie
 * and tests every moving object in them (solid for separation? same height? is the square pair walled off?) before it does any push
 * arithmetic. Before a bucket's update loop the frame workers do that scan for every zombie of the bucket and keep the surviving
 * neighbours in the stock order. When the zombie reaches its {@code separate()} the game thread replays the stock arithmetic over that
 * short list, on the neighbours' and its own <em>live</em> positions (the distance test, the push, {@code collideWith}); a zombie
 * with no list, a zombie that met anything but another zombie, and every call off the game thread run the stock method.
 * <p>Not exact: the list is made at the start of the bucket, so a neighbour that became (or stopped being) solid, changed height or was
 * walled off by a door during the bucket shows one bucket late. {@code devSepCheck} re-scans on the game thread at replay and counts
 * the lists that differ. Client single player only.
 */
public final class SepBatch {
    private SepBatch() {}

    static final Guard guard = new Guard("separateParallel");
    static boolean dev;
    static long buckets, zombies, replayed, bailed, mismatches, failures;
    static int chunk = 32;

    /** How the scan reaches the game. The real one is {@link Real}; tests use a fake. */
    interface Scan {
        /** The zombie's neighbours that survive the stock tests, in stock order, appended to {@code out}; false: it met a non-zombie (stock runs). Worker safe. */
        boolean scan(Object zombie, List<Object> out);
    }

    static volatile Scan scan;
    private static boolean active;
    private static Object[] keys = new Object[256];
    private static int[] vals = new int[256];       // index into start/count
    private static Object[] zs = new Object[256];
    private static int[] start = new int[256], count = new int[256];
    private static boolean[] bail = new boolean[256];
    private static Object[] flat = new Object[1024];
    private static int mask, used, nz;
    private static final ThreadLocal<ArrayList<Object>> tmp = ThreadLocal.withInitial(ArrayList::new);

    static void init() {
        boolean wanted = Settings.enabled && Settings.flag("separateParallel");
        // C-002: playerLosFast adds fields to IsoMovingObject; the retransform that follows may be refused ("attempted to change the schema")
        guard.on = wanted && !Settings.flag("playerLosFast");
        if (wanted && !guard.on) Log.say("separateParallel: off, it needs playerLosFast=false (C-002)");
        dev = guard.on && Settings.flag("devSepCheck");
        active = false;
        failures = 0;
    }

    static String status() {
        return "separateParallel: " + buckets + " buckets, " + zombies + " zombies scanned, " + replayed + " replayed, " + bailed + " stock"
            + (dev ? ", " + mismatches + " lists differ" : "") + (failures > 0 ? ", " + failures + " failures" : "");
    }

    /** MovingObjectUpdateSchedulerUpdateBucket.update entry (game thread): scans every zombie of the bucket. Never throws. */
    public static void prepare(Object bucket, int frame) {
        active = false;
        try {
            if (!guard.on || FrameBatch.width() <= 1 || !Threads.main()) return;
            if (zombie.network.GameServer.server || zombie.network.GameClient.client) return;
            List<?> list = ((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket).getBucket(frame);
            if (list == null) return;
            Scan k = scan;
            if (k == null) scan = k = new Real();
            int n = 0;
            for (int i = 0, m = list.size(); i < m; i++) {
                Object o = list.get(i);
                if (!(o instanceof zombie.characters.IsoZombie)) continue;
                if (n == zs.length) grow(n * 2);
                zs[n++] = o;
            }
            run(k, n);
        } catch (Throwable t) {
            active = false;
            failures++;
            guard.fail(t);
            dropAll();
        }
    }

    private static void dropAll() {
        try {
            Arrays.fill(zs, null);
            Arrays.fill(flat, null);
        } catch (Throwable ignore) { }
    }

    private static void grow(int to) {
        zs = Arrays.copyOf(zs, to);
        start = Arrays.copyOf(start, to);
        count = Arrays.copyOf(count, to);
        bail = Arrays.copyOf(bail, to);
    }

    /** Workers scan zs[0..n); the game thread files the lists. */
    static void run(Scan k, int n) {
        buckets++;
        zombies += n;
        if (n == 0) return;
        @SuppressWarnings("unchecked") List<Object>[] out = new List[n];
        final Object[] z = zs;
        final boolean[] b = bail;
        int tasks = (n + chunk - 1) / chunk;
        try {
            FrameBatch.run(tasks, t -> {
                int to = Math.min(n, (t + 1) * chunk);
                ArrayList<Object> l = tmp.get();
                for (int i = t * chunk; i < to; i++) {
                    l.clear();
                    boolean ok = k.scan(z[i], l);
                    b[i] = !ok;
                    out[i] = ok && !l.isEmpty() ? new ArrayList<>(l) : null;
                }
            });
        } finally {
            tmp.get().clear();
        }
        int size = Integer.highestOneBit(Math.max(8, n) * 2 - 1) << 1;
        if (keys.length < size) { keys = new Object[size]; vals = new int[size]; } else Arrays.fill(keys, 0, size, null);
        mask = size - 1;
        int at = 0;
        for (int i = 0; i < n; i++) {
            List<Object> l = out[i];
            int c = l == null ? 0 : l.size();
            if (at + c > flat.length) flat = Arrays.copyOf(flat, Math.max(flat.length * 2, at + c));
            start[i] = at;
            count[i] = c;
            for (int j = 0; j < c; j++) flat[at++] = l.get(j);
            int h = slot(z[i]);
            while (keys[h] != null) h = (h + 1) & mask;
            keys[h] = z[i];
            vals[h] = i;
        }
        used = at;
        nz = n;
        active = true;
    }

    private static int slot(Object o) {
        int h = System.identityHashCode(o);
        return (h ^ (h >>> 16)) & mask;
    }

    /** Bucket update exit, also on a throw: drops the lists. */
    public static void finish() {
        if (!active) return;
        active = false;
        Arrays.fill(flat, 0, used, null);
        Arrays.fill(zs, 0, nz, null);
        used = nz = 0;
        if (zs.length > 1 << 15) { zs = new Object[256]; start = new int[256]; count = new int[256]; bail = new boolean[256]; keys = new Object[256]; vals = new int[256]; flat = new Object[1024]; }
    }

    /** The zombie's slot, or -1: no list (not scanned this bucket). */
    static int find(Object z) {
        if (!active) return -1;
        int h = slot(z);
        Object k;
        while ((k = keys[h]) != null) {
            if (k == z) return vals[h];
            h = (h + 1) & mask;
        }
        return -1;
    }

    // ---- test seams ----
    static Object[] zsForTest() { return zs; }
    static void growForTest(int n) { grow(Math.max(n, zs.length)); }
    static boolean bailForTest(int s) { return bail[s]; }
    static int countForTest(int s) { return count[s]; }
    static Object itemForTest(int s, int k) { return flat[start[s] + k]; }

    // ---- the replay ----

    private static final zombie.iso.Vector2 vec = new zombie.iso.Vector2();

    /**
     * IsoMovingObject.separate entry. True: the push-apart was done here (stock skipped). False: stock runs. Game thread only; a throw
     * after the replay began finishes by running nothing more (stock would repeat the pushes), so it is caught inside.
     */
    public static boolean onSeparate(Object self) {
        boolean began = false;
        try {
            if (!active || !(self instanceof zombie.characters.IsoZombie z) || !Threads.main()) return false;
            int i = find(z);
            if (i < 0 || bail[i]) { if (i >= 0) bailed++; return false; }
            if (dev && devDiffers(z, i)) mismatches++;
            began = true;
            replay(z, start[i], count[i]);
            replayed++;
            return true;
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
            return began;
        }
    }

    /** The stock arithmetic over one list. Mirrors IsoMovingObject.separate for a zombie against zombies (R0 in the ledger). */
    static void replay(zombie.characters.IsoZombie z, int from, int n) {
        if (!z.isSolidForSeparate() || !z.isPushableForSeparate()) return;
        boolean server = zombie.network.GameServer.server;
        float cam = -1f;
        for (int j = 0; j < n; j++) {
            zombie.iso.IsoMovingObject o = (zombie.iso.IsoMovingObject) flat[from + j];
            if (o == z || !o.isSolidForSeparate()) continue;
            if (Math.abs(z.getZ() - o.getZ()) > 0.3f) continue;
            float w = z.getWidth() + o.getWidth();
            vec.x = z.getNextX() - o.getNextX();
            vec.y = z.getNextY() - o.getNextY();
            float len = vec.getLength();
            if (len >= w) continue;
            if (!server) {
                if (cam < 0f) cam = z.distToNearestCamCharacter();
                if (cam >= 60.0f) continue;
            }
            z.getNetworkCharacterAI().wasSeparated = true;
            if (z.isPushedByForSeparate(o)) {
                vec.setLength((len - w) / 8.0f);
                z.setNextX(z.getNextX() - vec.x);
                z.setNextY(z.getNextY() - vec.y);
            }
            z.collideWith(o);
        }
    }

    private static boolean devDiffers(zombie.characters.IsoZombie z, int i) {
        ArrayList<Object> now = new ArrayList<>();
        boolean ok = scan.scan(z, now);
        if (!ok) return true;
        if (now.size() != count[i]) return true;
        for (int j = 0; j < now.size(); j++) if (now.get(j) != flat[start[i] + j]) return true;
        return false;
    }

    // ---- the real scan ----

    /**
     * The stock loop's filters in stock order: each of the nine squares (the eight neighbours, then the zombie's own), skipping a missing
     * or empty square and a square walled off from the zombie's own; each object that is not the zombie and is solid for separation and
     * within 0.3 in height is kept; anything but a zombie among those ends the scan with "stock".
     */
    static final class Real implements Scan {
        @Override public boolean scan(Object who, List<Object> out) {
            zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) who;
            zombie.iso.IsoGridSquare cur = z.getCurrentSquare();
            if (cur == null) return false;
            zombie.iso.IsoGridSquare[] near = cur.getSurroundingSquares();
            for (int i = 0; i <= 8; i++) {
                zombie.iso.IsoGridSquare sq = i == 8 ? cur : near == null || i >= near.length ? null : near[i];
                if (sq == null) continue;
                ArrayList<zombie.iso.IsoMovingObject> mo = sq.getMovingObjects();
                if (mo.isEmpty()) continue;
                if (sq != cur && cur.isBlockedTo(sq)) continue;
                for (int k = 0; k < mo.size(); k++) {
                    zombie.iso.IsoMovingObject o = mo.get(k);
                    if (o == z || !o.isSolidForSeparate()) continue;
                    if (Math.abs(z.getZ() - o.getZ()) > 0.3f) continue;
                    if (!(o instanceof zombie.characters.IsoZombie)) return false;
                    out.add(o);
                }
            }
            return true;
        }
    }
}

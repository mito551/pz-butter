package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.List;

/**
 * Phase K8, {@code postupdateParallel}: the zombies' movement body ({@code IsoMovingObject.postupdate}) on the frame workers. Before a
 * bucket's post-update loop each zombie of the bucket runs {@code pzb$move()} (a rewritten copy of the body, see {@link PostRewrites})
 * on a worker, against the world as it is at that point. The zombie's movement fields are saved first. Wherever the body would leave
 * the zombie's own fields (a move to another square's list, virtualise, a vehicle's outline, special-object collide hooks, fence hop
 * or climb, vaulting, removal from the cell) a {@link #hazard()} call throws a stackless {@link #BAIL}; the task restores the fields and
 * that zombie runs the stock body at its turn. A zombie whose task finished keeps the computed fields and its turn skips the body
 * ({@code IsoMovingObject.postupdate} advice); the rest of its post-update chain is stock.
 * <p>Not exact against stock: a computed zombie moves against the world at the start of the loop, not after the zombies ahead of it in
 * the bucket (a door one of them breaks in its own post-update shows a bucket late). {@code devPostupdateCheck} runs the stock body at
 * the turn as well and counts movements that differ. Client single player only.
 */
public final class PostBatch {
    private PostBatch() {}

    static final Guard guard = new Guard("postupdateParallel");
    static boolean dev;
    static long buckets, zombies, done, bailed, failed, skipped, mismatches, failures;
    static int chunk = 16;

    /** Stackless: thrown by {@link #hazard()} on a task thread. */
    static final class Bail extends RuntimeException {
        Bail() { super(null, null, false, false); }
    }
    public static final RuntimeException BAIL = new Bail();

    private static final class Ctx { boolean in; zombie.iso.Vector2 tempo = new zombie.iso.Vector2(); org.joml.Vector2f collide; }
    private static final FrameBatch.Phase<Ctx> PHASE = new FrameBatch.Phase<>(Ctx::new);

    /** Called by the rewritten movement code before a shared-state call; a no-op anywhere but inside a batch task. */
    public static void hazard() {
        if (!inTask()) return;
        if (sampled.get() < SAMPLES) {
            try {
                StackWalker.getInstance().walk(frames -> frames.skip(1).findFirst())
                    .ifPresent(f -> note(f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName() + ":" + f.getLineNumber()));
            } catch (Throwable ignored) { }
        }
        throw BAIL;
    }

    // TODO: Variant rounds (V-002)
    /** In place of the movement code's setMovingSquare: on a task, a bail only when the call would change the zombie or a square's list. */
    public static void setMovingSquare(zombie.iso.IsoMovingObject o, zombie.iso.IsoGridSquare to) {
        if (!inTask()) { o.setMovingSquare(to); return; }
        if (o.getMovingSquare() != to || to != null && !to.getMovingObjects().contains(o)) hazard();
    }

    /** In place of the shared static vector that takes the collision result. */
    public static org.joml.Vector2f collideOut() {
        Ctx c = PHASE.ctx();
        return c.collide != null ? c.collide : (c.collide = new org.joml.Vector2f());
    }

    /** True when the shared collision checker is locked and stops at vehicle outlines. */
    static boolean collisionSafe(Class<?> map) {
        int locked = 0;
        for (var m : map.getDeclaredMethods())
            if (m.getName().equals("resolveCollision") && java.lang.reflect.Modifier.isSynchronized(m.getModifiers())) locked++;
        return locked == 2 && FastTransform.applied.contains("postupdateParallel|" + PostRewrites.CWO);
    }

    /** Only the first bails are looked at: enough to rank the reasons, no stack walks after that. */
    private static final int SAMPLES = 5000;
    private static final java.util.concurrent.atomic.AtomicInteger sampled = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.LongAdder> reasons = new java.util.concurrent.ConcurrentHashMap<>();

    static void note(String reason) {
        if (sampled.incrementAndGet() <= SAMPLES) reasons.computeIfAbsent(reason, k -> new java.util.concurrent.atomic.LongAdder()).increment();
    }

    /** The six most frequent reasons among the sampled bails (K8 and K9 together), or "" when nothing bailed. */
    static String why() {
        if (reasons.isEmpty()) return "";
        StringBuilder b = new StringBuilder("bailed because:");
        reasons.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue().sum(), x.getValue().sum())).limit(6)
            .forEach(e -> b.append(' ').append(e.getKey()).append(" x").append(e.getValue().sum()).append(';'));
        return b.toString();
    }

    static void resetWhyForTest() { sampled.set(0); reasons.clear(); }

    /** Count of threads currently inside a batch task: avoids ThreadLocal.get() on every callback/hazard outside batches. */
    private static final java.util.concurrent.atomic.AtomicInteger activeTasks = new java.util.concurrent.atomic.AtomicInteger();

    /** A batch task of another feature (ActionBatch) marks its thread so that hazard() bails there too. */
    static void enterTask() {
        Ctx c = PHASE.ctx();
        if (!c.in) { c.in = true; activeTasks.incrementAndGet(); }
    }
    static void leaveTask() {
        Ctx c = PHASE.ctx();
        if (c.in) { c.in = false; activeTasks.decrementAndGet(); }
    }
    static boolean inTask() { return activeTasks.get() != 0 && PHASE.ctx().in; }

    private static final VarHandle MOD = Game.field(zombie.MovingObjectUpdateSchedulerUpdateBucket.class, "frameMod", int.class);

    /** The bucket's frame mod: GameTime's per-object multiplier while its objects update. */
    static float frameMod(Object bucket) {
        try { return MOD == null ? 1f : (float) (int) MOD.get((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket); }
        catch (Throwable t) { return 1f; }
    }

    static void setMultiplier(float m) { zombie.GameTime.getInstance().perObjectMultiplier = m; }

    private static float mod = 1f;

    private static final VarHandle STOCK_TEMPO = stockTempo();

    private static VarHandle stockTempo() {
        try {
            return Game.lookup(zombie.iso.IsoMovingObject.class)
                .findStaticVarHandle(zombie.iso.IsoMovingObject.class, "tempo", zombie.iso.Vector2.class);
        } catch (Throwable t) { return null; }
    }

    /** The movement code's scratch vector: one per thread inside a batch task, the game's own static everywhere else. */
    public static zombie.iso.Vector2 tempo() {
        if (activeTasks.get() == 0 && STOCK_TEMPO != null) return (zombie.iso.Vector2) STOCK_TEMPO.get();
        Ctx c = PHASE.ctx();
        return c.in || STOCK_TEMPO == null ? c.tempo : (zombie.iso.Vector2) STOCK_TEMPO.get();
    }

    /** How the batch reaches a zombie. The real one is {@link Real}; tests use a fake. */
    interface Access {
        void save(Object z, int bank, int slot);
        void restore(Object z, int bank, int slot);
        /** Whether the zombie's movement fields equal the saved ones. */
        boolean same(Object z, int bank, int slot);
        /** The rewritten movement body; may throw {@link #BAIL}. */
        void move(Object z) throws Throwable;
        /** Room for n slots. */
        void ensure(int n);
        /** False for a zombie the batch must leave alone (its animation player does not exist yet: the body's getAnimationPlayer would create it from the shared pool). */
        boolean eligible(Object z);
    }

    static volatile Access access;
    static final byte NONE = 0, DONE = 1, BAILED = 2, FAILED = 3;
    private static boolean active;
    private static Object[] zs = new Object[256], keys = new Object[512];
    private static int[] vals = new int[512];
    private static byte[] state = new byte[256];
    private static boolean[] used = new boolean[256];
    private static int mask, nz;
    private static int devSlot = -1;

    static void init() {
        WorldExit.join("postupdateParallel", () -> Arrays.fill(keys, null)).holds(() -> WorldExit.filled(keys));
        boolean wanted = Settings.enabled && Settings.flag("postupdateParallel");
        // C-002: playerLosFast adds fields to IsoMovingObject; the retransform that follows may be refused ("attempted to change the schema")
        guard.on = wanted && !Settings.flag("playerLosFast");
        if (wanted && !guard.on) Log.say("postupdateParallel: off, it needs playerLosFast=false (C-002)");
        dev = guard.on && Settings.flag("devPostupdateCheck");
        active = false;
        failures = 0;
    }

    static String status() {
        return "postupdateParallel: " + buckets + " buckets, " + zombies + " zombies, " + done + " done on workers, " + bailed + " bailed, " + failed + " failed, " + skipped + " bodies skipped"
            + (dev ? ", " + mismatches + " differ from stock" : "") + (failures > 0 ? ", " + failures + " failures" : "");
    }

    /** MovingObjectUpdateSchedulerUpdateBucket.postupdate entry (game thread): runs the zombies' movement. Never throws. */
    public static void prepare(Object bucket, int frame) {
        active = false;
        try {
            if (!guard.on || FrameBatch.width() <= 1 || !Threads.main()) return;
            if (zombie.network.GameServer.server || zombie.network.GameClient.client) return;
            List<?> list = ((zombie.MovingObjectUpdateSchedulerUpdateBucket) bucket).getBucket(frame);
            if (list == null) return;
            Access a = access;
            if (a == null) {
                if (!collisionSafe(zombie.pathfind.PolygonalMap2.class)) {   // without both, workers share the checker's lists and pools
                    guard.on = false;
                    Log.say("postupdateParallel off: the collision check is not locked");
                    return;
                }
                access = a = new Real();
            }
            mod = frameMod(bucket);
            int n = 0;
            for (int i = 0, m = list.size(); i < m; i++) {
                Object o = list.get(i);
                if (!(o instanceof zombie.characters.IsoZombie z) || z.getCurrentSquare() == null || !a.eligible(z)) continue;
                if (n == zs.length) { zs = Arrays.copyOf(zs, n * 2); state = Arrays.copyOf(state, n * 2); used = Arrays.copyOf(used, n * 2); }
                zs[n++] = o;
            }
            run(a, n);
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
        }
    }

    static void run(Access a, int n) {
        buckets++;
        zombies += n;
        if (n == 0) return;
        a.ensure(n);
        Arrays.fill(state, 0, n, NONE);
        Arrays.fill(used, 0, n, false);
        nz = n;
        final Object[] z = zs;
        final byte[] st = state;
        try { setMultiplier(mod); } catch (Throwable ignore) { }   // not under test: GameTime is the game's
        activeTasks.incrementAndGet();
        try {
        PHASE.runChunked(n, chunk, (c, i) -> {
            a.save(z[i], 0, i);
            c.in = true;
            try {
                a.move(z[i]);
                if (dev) a.save(z[i], 1, i);
                st[i] = DONE;
            } catch (Bail b) {
                a.restore(z[i], 0, i);
                st[i] = BAILED;
            } catch (Throwable e) {
                a.restore(z[i], 0, i);
                st[i] = FAILED;
            } finally { c.in = false; }
        });
        } finally { activeTasks.decrementAndGet(); try { setMultiplier(1.0f); } catch (Throwable ignore) { } }
        int size = Integer.highestOneBit(Math.max(8, n) * 2 - 1) << 1;
        if (keys.length < size) { keys = new Object[size]; vals = new int[size]; } else Arrays.fill(keys, 0, size, null);
        mask = size - 1;
        for (int i = 0; i < n; i++) {
            if (st[i] == DONE) done++; else if (st[i] == BAILED) bailed++; else failed++;
            int h = slot(z[i]);
            while (keys[h] != null) h = (h + 1) & mask;
            keys[h] = z[i];
            vals[h] = i;
        }
        active = true;
    }

    private static int slot(Object o) {
        int h = System.identityHashCode(o);
        return (h ^ (h >>> 16)) & mask;
    }

    private static int find(Object z) {
        int h = slot(z);
        Object k;
        while ((k = keys[h]) != null) {
            if (k == z) return vals[h];
            h = (h + 1) & mask;
        }
        return -1;
    }

    /**
     * Bucket post-update exit, also on a throw: a zombie whose computed movement was never consumed (the loop skipped it) goes back
     * to its saved fields, so nothing is applied that stock would not have applied.
     */
    public static void finish() {
        try {
            Access a = access;
            if (a != null && nz > 0) {   // also after a failed run: tasks that finished must not leave their move applied
                for (int i = 0; i < nz; i++) if (state[i] == DONE && !used[i]) a.restore(zs[i], 0, i);
            }
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
        } finally {
            active = false;
            devSlot = -1;
            Arrays.fill(zs, 0, Math.min(nz, zs.length), null);
            nz = 0;
            if (zs.length > 1 << 15) { zs = new Object[256]; state = new byte[256]; used = new boolean[256]; keys = new Object[512]; vals = new int[512]; }
        }
    }

    /**
     * IsoMovingObject.postupdate entry. True: the movement body was already done on a worker (the stock body is skipped). False: the
     * stock body runs (nothing computed, bailed, failed, or the dev check wants the stock result too). Game thread; never throws.
     */
    public static boolean onMove(Object self) {
        try {
            if (!active || !Threads.main()) return false;
            int i = find(self);
            if (i < 0 || state[i] != DONE || used[i]) return false;
            used[i] = true;
            if (dev) {
                Access a = access;
                devSlot = i;
                a.restore(self, 0, i);   // the stock body runs from the saved start; onMoveExit compares with the worker's result
                return false;
            }
            skipped++;
            return true;
        } catch (Throwable t) {
            failures++;
            guard.fail(t);
            return false;
        }
    }

    /** IsoMovingObject.postupdate exit (dev check): the stock body's fields against the worker's. */
    public static void onMoveExit(Object self) {
        if (devSlot < 0) return;
        try {
            int i = devSlot;
            devSlot = -1;
            if (zs[i] == self && !access.same(self, 1, i)) {
                if (mismatches++ == 0) Log.say("devPostupdateCheck: a zombie's movement on a worker differs from the stock body");
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    // ---- test seams ----
    static Object[] zsForTest() { return zs; }
    static void prepareForTest(int n) { if (zs.length < n) { zs = Arrays.copyOf(zs, n); state = Arrays.copyOf(state, n); used = Arrays.copyOf(used, n); } }
    static void activeForTest(boolean v) { active = v; }

    // ---- the real access ----

    /** Saves the fields the movement body writes into per-slot arrays (two banks: the start state, and the worker's result for the dev check). */
    static final class Real implements Access {
        static final String[] F = {"lastX", "ly", "lz", "nx", "ny", "x", "y", "z", "impulsex", "impulsey", "lastCollideTime"};
        static final String[] B = {"collidedE", "collidedN", "collidedS", "collidedW", "collidedThisFrame", "collidedWithDoor", "collidedWithVehicle", "altCollide", "firstUpdate"};
        static final String[] O = {"current", "last", "square", "collidedObject", "collideType", "lastTargettedBy", "movingSq"};
        final VarHandle[] f = new VarHandle[F.length], b = new VarHandle[B.length], o = new VarHandle[O.length];
        final VarHandle since;
        final MethodHandle move;
        float[][][] sf = new float[2][][];
        boolean[][][] sb = new boolean[2][][];
        Object[][][] so = new Object[2][][];
        int[][] si = new int[2][];

        Real() throws ReflectiveOperationException {
            for (int i = 0; i < F.length; i++) f[i] = handle(F[i]);
            for (int i = 0; i < B.length; i++) b[i] = handle(B[i]);
            for (int i = 0; i < O.length; i++) o[i] = handle(O[i]);
            since = handle("timeSinceZombieAttack");
            move = Game.method(zombie.iso.IsoMovingObject.class, PostRewrites.MOVE, MethodType.methodType(void.class));
            if (move == null) throw new IllegalStateException("no pzb$move (IsoMovingObject was not rewritten)");
        }

        private static VarHandle handle(String name) throws ReflectiveOperationException {
            Class<?> c = zombie.iso.IsoMovingObject.class;
            while (c != null) {
                try {
                    Class<?> t = c.getDeclaredField(name).getType();
                    VarHandle h = Game.field(c, name, t);
                    if (h == null) throw new IllegalStateException("no field " + name);
                    return h;
                } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            }
            throw new NoSuchFieldException(name);
        }

        @Override public synchronized void ensure(int n) {
            for (int k = 0; k < 2; k++) {
                if (sf[k] != null && sf[k].length >= n) continue;
                int m = Math.max(n, sf[k] == null ? 256 : sf[k].length * 2);
                sf[k] = new float[m][F.length]; sb[k] = new boolean[m][B.length]; so[k] = new Object[m][O.length]; si[k] = new int[m];
            }
        }

        @Override public void save(Object z, int bank, int s) {
            float[] ff = sf[bank][s]; boolean[] bb = sb[bank][s]; Object[] oo = so[bank][s];
            for (int i = 0; i < ff.length; i++) ff[i] = (float) f[i].get((zombie.iso.IsoMovingObject) z);
            for (int i = 0; i < bb.length; i++) bb[i] = (boolean) b[i].get((zombie.iso.IsoMovingObject) z);
            for (int i = 0; i < oo.length; i++) oo[i] = (Object) o[i].get((zombie.iso.IsoMovingObject) z);
            si[bank][s] = (int) since.get((zombie.iso.IsoMovingObject) z);
        }

        @Override public void restore(Object z, int bank, int s) {
            float[] ff = sf[bank][s]; boolean[] bb = sb[bank][s]; Object[] oo = so[bank][s];
            zombie.iso.IsoMovingObject m = (zombie.iso.IsoMovingObject) z;
            for (int i = 0; i < ff.length; i++) f[i].set(m, ff[i]);
            for (int i = 0; i < bb.length; i++) b[i].set(m, bb[i]);
            for (int i = 0; i < oo.length; i++) o[i].set(m, oo[i]);
            since.set(m, si[bank][s]);
        }

        @Override public boolean same(Object z, int bank, int s) {
            float[] ff = sf[bank][s]; boolean[] bb = sb[bank][s]; Object[] oo = so[bank][s];
            zombie.iso.IsoMovingObject m = (zombie.iso.IsoMovingObject) z;
            for (int i = 0; i < ff.length; i++) if (Float.floatToIntBits((float) f[i].get(m)) != Float.floatToIntBits(ff[i])) return false;
            for (int i = 0; i < bb.length; i++) if ((boolean) b[i].get(m) != bb[i]) return false;
            for (int i = 0; i < oo.length; i++) if ((Object) o[i].get(m) != oo[i]) return false;
            return (int) since.get(m) == si[bank][s];
        }

        @Override public void move(Object z) throws Throwable { move.invoke((zombie.iso.IsoMovingObject) z); }

        private final VarHandle anim = Game.field(zombie.characters.IsoGameCharacter.class, "animPlayer", zombie.core.skinnedmodel.animation.AnimationPlayer.class);

        @Override public boolean eligible(Object z) { return anim != null && anim.get((zombie.characters.IsoGameCharacter) z) != null; }
    }
}

package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

// TODO: Variant rounds (V-008)
/**
 * Phase K worker pipeline, the scheduler's start of frame (K6): {@code schedulerClassifyParallel} and {@code schedulerFillParallel}.
 * <ul>
 * <li>Classify: the per-object simulation level (the game's own classifier, which only reads) is computed on the frame workers in
 * chunks; the game thread then files each object into its level's bucket in set order, as stock does.</li>
 * <li>Fill (needs classify): the workers also read each object's missing-square flag and its bucket list slot (id modulo the level's
 * frame mod); the game thread files from those arrays and, for the rare object whose square was missing, fixes the square and
 * classifies it again itself, so every result is the stock one.</li>
 * <li>A throw in a task is logged once and both keys latch off for the session; that frame is finished serially (the tasks write
 * only their own array cells, so nothing needs undoing). Stands down when the sim-lod keys are on (they adjust the level on the game
 * thread only).</li>
 * <li>{@code devSchedCheck} recomputes every level on the game thread and counts differences; {@code devSchedFillCheck} compares
 * every bucket list with a serial fill of the same levels.</li>
 * </ul>
 */
public final class PipeBatch {
    private PipeBatch() {}

    static final Guard classifyGuard = new Guard("schedulerClassifyParallel");
    static final Guard fillGuard = new Guard("schedulerFillParallel");
    static boolean devClassify, devFill;
    static long frames, objects, flagged, deferred, classifyMismatches, fillMismatches, failures;
    /** A worker's level answer for an object the game thread classifies itself. */
    static final int DEFER = -1;
    static int chunk = 64;
    private static boolean failedOnce;

    static void init() {
        WorldExit.join("schedulerClassifyParallel", () -> java.util.Arrays.fill(objBuf[0], null)).holds(() -> WorldExit.filled(objBuf[0]));
        boolean on = Settings.enabled && Settings.flag("schedulerClassifyParallel");
        classifyGuard.on = on;
        fillGuard.on = on && Settings.flag("schedulerFillParallel");
        devClassify = on && Settings.flag("devSchedCheck");
        devFill = fillGuard.on && Settings.flag("devSchedFillCheck");
        failedOnce = false;
        failures = 0;
    }

    /** How the start of frame reaches the game. The real one is {@link Real}; tests use a fake. */
    interface Sched {
        /** Frame counter up by one and every bucket cleared (the first two things stock does). */
        void begin();
        /** The cell's moving objects into {@code into[0]} (grown as needed); returns how many. */
        int objects(Object[][] into);
        boolean missingSquare(Object o);
        void fixSquare(Object o);
        /** The object's simulation level as its bucket's index; pure reads. */
        int level(Object o);
        /**
         * True when classifying o would write: the classifier reaches IsoGameCharacter.getMinimumSimulationLevel ->
         * isRagdollSimulationActive -> getAnimationPlayer, which releases and reallocates a player whose model is no longer the
         * character's body model. Such an object is classified on the game thread, in set order.
         */
        default boolean writesOnClassify(Object o) { return false; }
        /** The bucket list slot of o under that level (id modulo the level's frame mod). */
        int slot(Object o, int level);
        /** Appends o to the level's bucket: list slot, or (slot &lt; 0) the bucket's own add. */
        void add(int level, int slot, Object o);
        /** The current contents of one bucket list (dev check). */
        List<?> list(int level, int slot);
        int levels();
        int mod(int level);
    }

    static volatile Sched sched;
    private static final Object[][] objBuf = {new Object[1024]};
    private static int[] lv = new int[1024], sl = new int[1024];
    private static boolean[] miss = new boolean[1024];

    /** Whether the start of frame is ours this frame; the horde scheduler takes its zombies at UpdateBucket.add, which the fill passes by. */
    static boolean enabled() {
        return classifyGuard.on && !pzbutter.horde.Sched.scan && FrameBatch.width() > 1 && Threads.main();
    }

    /**
     * MovingObjectUpdateScheduler.startFrame entry. True: the frame's start was done here (the stock body is skipped). False: nothing
     * was touched. Game thread, never throws.
     */
    public static boolean onStartFrame(Object scheduler) {
        try {
            if (!enabled()) return false;
            if (zombie.network.GameServer.server) return false;
            Sched s = sched;
            if (s == null) sched = s = new Real(scheduler);
            try {
                run(s);
            } catch (Throwable t) {
                // the frame has begun (counter bumped, buckets cleared): stock must not run it again
                classifyGuard.on = false;
                fillGuard.on = false;
                Log.say("schedulerClassifyParallel off: " + t);
            }
            return true;
        } catch (Throwable t) {
            classifyGuard.on = false;
            fillGuard.on = false;
            Log.say("schedulerClassifyParallel off: " + t);
            return false;
        }
    }

    static void run(Sched s) {
        s.begin();
        int n = s.objects(objBuf);
        frames++;
        objects += n;
        if (n == 0) return;
        Object[] o = objBuf[0];
        if (lv.length < n) { int m = Math.max(n, lv.length * 2); lv = new int[m]; sl = new int[m]; miss = new boolean[m]; }
        boolean fill = fillGuard.on;
        try {
            if (!fill) for (int i = 0; i < n; i++) if (s.missingSquare(o[i])) s.fixSquare(o[i]);
            final boolean f = fill;
            final int[] L = lv, S = sl;
            final boolean[] M = miss;
            int tasks = (n + chunk - 1) / chunk;
            FrameBatch.run(tasks, t -> {
                int to = Math.min(n, (t + 1) * chunk);
                for (int i = t * chunk; i < to; i++) {
                    Object x = o[i];
                    if (f) M[i] = s.missingSquare(x);
                    if (s.writesOnClassify(x)) { L[i] = DEFER; continue; }
                    int l = s.level(x);
                    L[i] = l;
                    if (f) S[i] = s.slot(x, l);
                }
            });
            if (devClassify) checkClassify(s, o, n, fill);
        } catch (Throwable t) {
            fail(t);
            serial(s, o, n);
            return;
        }
        for (int i = 0; i < n; i++) {
            if (fill) {
                if (miss[i]) { flagged++; s.fixSquare(o[i]); lv[i] = s.level(o[i]); sl[i] = s.slot(o[i], lv[i]); }
                else if (lv[i] == DEFER) { deferred++; lv[i] = s.level(o[i]); sl[i] = s.slot(o[i], lv[i]); }
                s.add(lv[i], sl[i], o[i]);
            } else {
                if (lv[i] == DEFER) { deferred++; lv[i] = s.level(o[i]); }
                s.add(lv[i], -1, o[i]);
            }
        }
        if (devFill) checkFill(s, o, n);
        java.util.Arrays.fill(o, 0, n, null);
    }

    /** Stock's loop: fix the square, classify, file. Used to finish a frame after a failed task. */
    private static void serial(Sched s, Object[] o, int n) {
        for (int i = 0; i < n; i++) {   // nothing was filed yet: the tasks write only their own array cells
            if (s.missingSquare(o[i])) s.fixSquare(o[i]);
            s.add(s.level(o[i]), -1, o[i]);
        }
        java.util.Arrays.fill(o, 0, n, null);
    }

    private static void checkClassify(Sched s, Object[] o, int n, boolean fill) {
        for (int i = 0; i < n; i++) {
            if ((fill && miss[i]) || lv[i] == DEFER) continue;   // classified again on the game thread (fixed square, stale player)
            int want = s.level(o[i]);
            if (want != lv[i]) {
                if (classifyMismatches++ == 0) Log.say("devSchedCheck: level of object " + i + " is " + lv[i] + " on a worker, " + want + " on the game thread");
            }
        }
    }

    private static void checkFill(Sched s, Object[] o, int n) {
        int levels = s.levels();
        @SuppressWarnings("unchecked") ArrayList<Object>[][] want = new ArrayList[levels][];
        for (int l = 0; l < levels; l++) {
            want[l] = new ArrayList[Math.max(1, s.mod(l))];
            for (int k = 0; k < want[l].length; k++) want[l][k] = new ArrayList<>();
        }
        for (int i = 0; i < n; i++) want[lv[i]][sl[i]].add(o[i]);
        for (int l = 0; l < levels; l++)
            for (int k = 0; k < want[l].length; k++) {
                List<?> got = s.list(l, k);
                boolean same = got.size() == want[l][k].size();
                for (int j = 0; same && j < got.size(); j++) same = got.get(j) == want[l][k].get(j);
                if (!same && fillMismatches++ == 0) Log.say("devSchedFillCheck: bucket " + l + "/" + k + " holds " + got.size() + ", a serial fill gives " + want[l][k].size());
            }
    }

    private static void fail(Throwable t) {
        failures++;
        classifyGuard.on = false;
        fillGuard.on = false;
        if (failedOnce) return;
        failedOnce = true;
        Log.say("schedulerClassifyParallel off for the session: a task threw " + t);
    }

    static String status() {
        return String.format(java.util.Locale.ROOT, "scheduler start of frame: %d frames, %d objects, %d fixed after a missing square, %d stale animation players on the game thread, %d failures; dev: %d level mismatches, %d bucket mismatches",
            frames, objects, flagged, deferred, failures, classifyMismatches, fillMismatches);
    }

    // ---- the game ----

    static final class Real implements Sched {
        private static final Class<?> SCHED = zombie.MovingObjectUpdateScheduler.class;
        private static final VarHandle COUNTER = Game.field(SCHED, "frameCounter", long.class);
        private static final VarHandle LEVELS = Game.field(SCHED, "simulationLevels", zombie.MovingObjectUpdateSchedulerUpdateBucket[].class);
        private static final VarHandle MOD = Game.field(zombie.MovingObjectUpdateSchedulerUpdateBucket.class, "frameMod", int.class);
        private static final MethodHandle CLASSIFY = Game.method(SCHED, "getUpdateSchedulerSimulationLevelForObject",
            MethodType.methodType(zombie.UpdateSchedulerSimulationLevel.class, zombie.iso.IsoMovingObject.class, float.class));

        private final zombie.MovingObjectUpdateScheduler sch;
        private final zombie.MovingObjectUpdateSchedulerUpdateBucket[] buckets;
        private volatile float fps;

        Real(Object scheduler) {
            sch = (zombie.MovingObjectUpdateScheduler) scheduler;
            buckets = (zombie.MovingObjectUpdateSchedulerUpdateBucket[]) LEVELS.get(sch);
            if (COUNTER == null || MOD == null || CLASSIFY == null || buckets == null) throw new IllegalStateException("scheduler members missing");
        }

        public void begin() {
            COUNTER.set(sch, (long) COUNTER.get(sch) + 1L);
            for (var b : buckets) b.clear();
            fps = zombie.GameWindow.averageFPS;
            if (ZombieLod.simDriveGuard.on) ZombieLod.refreshDriveMode();
        }

        public int objects(Object[][] into) {
            var set = zombie.iso.IsoWorld.instance.getCell().getObjectList();
            int n = set.size();
            if (into[0].length < n + 1) into[0] = new Object[Math.max(n + 1, into[0].length * 2)];
            Object[] a = into[0];
            int i = 0;
            for (var o : set) { if (i == a.length) { a = java.util.Arrays.copyOf(a, i * 2); into[0] = a; } a[i++] = o; }
            return i;
        }

        public boolean missingSquare(Object o) { return ((zombie.iso.IsoMovingObject) o).getCurrentSquare() == null; }
        public void fixSquare(Object o) { ((zombie.iso.IsoMovingObject) o).setCurrentSquareFromPosition(); }

        public int level(Object o) {
            try {
                zombie.iso.IsoMovingObject mo = (zombie.iso.IsoMovingObject) o;
                zombie.UpdateSchedulerSimulationLevel l = (zombie.UpdateSchedulerSimulationLevel) CLASSIFY.invokeExact(sch, mo, fps);
                if ((ZombieLod.simGuard.on || ZombieLod.simDriveGuard.on) && l != zombie.UpdateSchedulerSimulationLevel.SIXTEENTH && !Nearness.isLocalPlayer(mo)) {
                    float minDist = Nearness.distTo(mo);
                    if (minDist == Float.MAX_VALUE) minDist = 1e8f;
                    zombie.UpdateSchedulerSimulationLevel lo = ZombieLod.effectiveSimLevel(l, minDist, mo instanceof zombie.characters.IsoZombie);
                    if (lo != l) l = lo.max(mo.getMinimumSimulationLevel());
                }
                return l.getUpdateOrderIndex();
            } catch (RuntimeException | Error e) { throw e; }
            catch (Throwable t) { throw new RuntimeException(t); }
        }

        private static final VarHandle ANIM = Game.field(zombie.characters.IsoGameCharacter.class, "animPlayer", zombie.core.skinnedmodel.animation.AnimationPlayer.class);

        /** getAnimationPlayer's replace test, read only: a player is held and its model is not the body model (both pure reads). */
        @Override public boolean writesOnClassify(Object o) {
            if (!(o instanceof zombie.characters.IsoGameCharacter c)) return false;
            if (ANIM == null) return true;   // cannot tell: the game thread classifies every character
            var p = (zombie.core.skinnedmodel.animation.AnimationPlayer) ANIM.get(c);
            return p != null && p.getModel() != zombie.core.skinnedmodel.ModelManager.instance.getBodyModel(c);
        }

        public int slot(Object o, int level) { return ((zombie.iso.IsoMovingObject) o).getID() % (int) MOD.get(buckets[level]); }
        public void add(int level, int slot, Object o) {
            if (slot < 0) buckets[level].add((zombie.iso.IsoMovingObject) o);
            else buckets[level].getBucket(slot).add((zombie.iso.IsoMovingObject) o);
        }
        public List<?> list(int level, int slot) { return buckets[level].getBucket(slot); }
        public int levels() { return buckets.length; }
        public int mod(int level) { return (int) MOD.get(buckets[level]); }
    }
}

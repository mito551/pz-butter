package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

import zombie.core.skinnedmodel.animation.AnimationPlayer;

public final class AnimBatch {
    /** How AnimBatch reaches one player. The real one uses handles on AnimationPlayer; tests use a fake. */
    interface Access {
        boolean eligible(Object p);
        boolean pending(Object p);
        void pending(Object p, boolean v);
        /** pending true -> false atomically; true when this caller won it. A player re-deferred in one window sits in the queue twice. */
        boolean claim(Object p);
        float dt(Object p);
        void dt(Object p, float v);
        void bones(Object p, float dt) throws Throwable;
        void failed(Object p, Throwable t);
        /** animBatchAsync: claims the player for its bone math (the pending flag stays up until {@link #release}); false when pending is down or another caller holds it. Default: the plain claim. */
        default boolean tryClaim(Object p) { return claim(p); }
        /** animBatchAsync: the bone math is done: pending down, claim given back. */
        default void release(Object p) { }
        /** The 8c-a anim skip's decision for this update, recorded for onAnimEnter; false with those keys off. */
        boolean skipsThisUpdate(Object p);
    }

    static final Guard guard = new Guard("animBonesParallel");
    static volatile Access access;
    private static boolean want;
    static long deferred, forced, batches;
    /** Counts begin() calls: what a worker computed is good until the next one (shadowPrep). */
    static volatile long frame;
    /** animBatchAsync: flush returns after starting the batch; touch waits for a player a worker holds; the next begin() (or a join) ends the batch. */
    static volatile boolean asyncOn;
    private static FrameBatch.Pipe inflight;
    private static final Object[] NONE = new Object[0];
    private static Object[] inflightQ = NONE;
    static volatile boolean flying;

    private static Object[] queue = new Object[256];
    private static int count;
    private static boolean collecting;
    private static Thread owner;
    private static final ConcurrentLinkedQueue<Failure> errors = new ConcurrentLinkedQueue<>();

    private record Failure(Object p, Throwable t) {}

    static void init() {
        want = Settings.enabled && Settings.flag("animBonesParallel");
        asyncOn = want && Settings.flag("animBatchAsync");
        guard.on = want;
        access = null;
    }

    private static void bind() {
        Class<AnimationPlayer> ap = AnimationPlayer.class;
        VarHandle pending = Game.field(ap, "pzb$pending", boolean.class);
        VarHandle dt = Game.field(ap, "pzb$dt", float.class);
        MethodHandle bonesRaw = Game.method(ap, "pzb$bones", MethodType.methodType(void.class, float.class));
        VarHandle claimH = Game.field(ap, "pzb$claim", int.class);
        if (claimH == null) asyncOn = false;
        if (pending == null || dt == null || bonesRaw == null) {
            guard.fail(new IllegalStateException("animBonesParallel: no pzb$ members"));
            return;
        }
        MethodHandle bones = bonesRaw.asType(MethodType.methodType(void.class, AnimationPlayer.class, float.class));
        access = new Access() {
            public boolean eligible(Object p) {
                AnimationPlayer a = (AnimationPlayer) p;
                return a.parentPlayer == null && a.getRagdollController() == null && !a.isRecording()
                    && a.getIsoGameCharacter() instanceof zombie.characters.IsoZombie
                    && !LimbsCoord.owns(a.getIsoGameCharacter());
            }
            public boolean pending(Object p) { return (boolean) pending.get((AnimationPlayer) p); }
            public void pending(Object p, boolean v) { pending.set((AnimationPlayer) p, v); }
            public boolean claim(Object p) { return pending.compareAndSet((AnimationPlayer) p, true, false); }
            public boolean tryClaim(Object p) {
                if (claimH == null || !claimH.compareAndSet((AnimationPlayer) p, 0, 1)) return false;
                if (!(boolean) pending.get((AnimationPlayer) p)) { claimH.set((AnimationPlayer) p, 0); return false; }   // finished by someone else meanwhile
                return true;
            }
            public void release(Object p) { pending.set((AnimationPlayer) p, false); if (claimH != null) claimH.set((AnimationPlayer) p, 0); }
            public float dt(Object p) { return (float) dt.get((AnimationPlayer) p); }
            public void dt(Object p, float v) { dt.set((AnimationPlayer) p, v); }
            public void bones(Object p, float dt) throws Throwable { bones.invokeExact((AnimationPlayer) p, dt); }
            public void failed(Object p, Throwable t) { zombie.core.logger.ExceptionLogger.logException(t); }
            public boolean skipsThisUpdate(Object p) {
                if (!AnimSkip.distGuard.on && !AnimSkip.offGuard.on) return false;
                boolean skip = ZombiePatches.decideSkip(p, FrameClock.frameNo);
                AnimSkip.decidedFor = p;
                AnimSkip.decidedSkip = skip;
                return skip;
            }
        };
    }

    /** MovingObjectUpdateScheduler.postupdate entry, game thread. Never throws: it runs in advice. */
    public static void begin() {
        try {
            join();
            if (want && access == null && "on".equals(FastTransform.status.get("animBonesParallel"))) bind();
            owner = Thread.currentThread();
            AnimSkip.decidedFor = null;
            frame++;
            collecting = guard.on && access != null && FrameBatch.guard.on;
        } catch (Throwable t) { collecting = false; guard.fail(t); }
    }

    public static boolean defer(Object p, float dt) {
        Access a = access;
        if (!collecting || Thread.currentThread() != owner || a == null) return false;
        try {
            if (!a.eligible(p)) return false;
            if (a.pending(p)) touch(p);
            // an update the anim skip thins out is cheap: it stays on the game thread, where its skip applies, and a
            // worker only ever runs a full rebuild (the skip's decision is made on the game thread, which can read it)
            if (a.skipsThisUpdate(p)) return false;
            a.dt(p, dt);
            a.pending(p, true);
            if (count == queue.length) queue = Arrays.copyOf(queue, count * 2);
            queue[count++] = p;
            deferred++;
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** The player whose bones this thread is computing right now: the rewritten accessors the bones call must not wait for the player they are part of (C-176). */
    private static final ThreadLocal<Object> computing = new ThreadLocal<>();

    private static void bonesOf(Access a, Object p) throws Throwable {
        computing.set(p);
        try { a.bones(p, a.dt(p)); } finally { computing.remove(); }
    }

    public static void touch(Object p) {
        Access a = access;
        if (a == null) return;
        try {
            if (Thread.currentThread() != owner) {          // another thread: only a batch in flight is waited for, a collecting window is not ours to touch
                if (flying && a.pending(p) && computing.get() != p) waitDone(a, p);
                return;
            }
            if (!a.pending(p)) return;
            if (asyncOn) {
                if (computing.get() == p) return;            // our own bones call an accessor of this player: it is being computed, not waited for
                if (a.tryClaim(p)) {
                    try { bonesOf(a, p); forced++; }
                    catch (Throwable t) { a.failed(p, t); }
                    finally { a.release(p); }
                } else waitDone(a, p);                       // a worker holds it: its bones are finished when pending goes down
                return;
            }
            a.pending(p, false);
            try {
                a.bones(p, a.dt(p));
                forced++;
            } catch (Throwable t) {
                a.failed(p, t);
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    private static void waitDone(Access a, Object p) {
        long deadline = System.nanoTime() + 2_000_000_000L;   // a worker never takes this long; a stuck one must not hang the game
        while (a.pending(p) && System.nanoTime() < deadline) java.util.concurrent.locks.LockSupport.parkNanos(20_000L);
    }

    private static void runOne(Object p) {
        try {
            Access a = access;
            if (a == null || !(asyncOn ? a.tryClaim(p) : a.claim(p))) return;   // two queue entries for one player: only one worker runs it
            try { bonesOf(a, p); } finally { if (asyncOn) a.release(p); }
            SkinPre.after(p);
            ShadowPrep.after(p);
        } catch (Throwable t) {
            errors.add(new Failure(p, t));
        }
    }

    public static void flush() {
        collecting = false;
        AnimSkip.decidedFor = null;
        if (count == 0) return;
        batches++;
        Throwable problem = null;
        if (asyncOn) {   // the batch runs behind the rest of the frame; join() ends it at the next begin()
            try {
                inflightQ = Arrays.copyOf(queue, count);
                final Object[] q = inflightQ;
                inflight = FrameBatch.startPipe(count, i -> runOne(q[i]));
                if (inflight != null) { inflight.behind(AnimBatch::join); flying = true; Arrays.fill(queue, 0, count, null); count = 0; return; }
            } catch (Throwable t) { problem = t; }
        }
        try {
            FrameBatch.run(count, i -> runOne(queue[i]));
            Failure f;
            while ((f = errors.poll()) != null) access.failed(f.p(), f.t());
        } catch (Throwable t) {
            problem = t;
        } finally {
            Arrays.fill(queue, 0, count, null);
            count = 0;
        }
        if (problem != null) guard.fail(problem);
    }

    /** Ends a batch flush() left running: waits for its workers and reports their failures. Game thread. */
    public static void join() {
        FrameBatch.Pipe p = inflight;
        if (p == null) return;
        inflight = null;
        try {
            p.finish();
            Failure f;
            while ((f = errors.poll()) != null) access.failed(f.p(), f.t());
        } catch (Throwable t) { guard.fail(t); }
        finally { flying = false; inflightQ = NONE; }
    }

    static String status() {
        return String.format(Locale.ROOT, "animBonesParallel: %d deferred, %d forced early, %d batches", deferred, forced, batches);
    }

    static void resetForTest() {
        try { join(); } catch (Throwable ignored) { }
        asyncOn = false; flying = false; inflight = null;
        Arrays.fill(queue, 0, count, null);
        count = 0;
        errors.clear();
        deferred = forced = batches = 0;
        collecting = false;
        owner = null;
    }
}

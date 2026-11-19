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
    }

    static final Guard guard = new Guard("animBonesParallel");
    static volatile Access access;
    private static boolean want;
    static long deferred, forced, batches;

    private static Object[] queue = new Object[256];
    private static int count;
    private static boolean collecting;
    private static Thread owner;
    private static final ConcurrentLinkedQueue<Failure> errors = new ConcurrentLinkedQueue<>();

    private record Failure(Object p, Throwable t) {}

    static void init() {
        want = Settings.enabled && Settings.flag("animBonesParallel");
        guard.on = want;
        access = null;
    }

    private static void bind() {
        Class<AnimationPlayer> ap = AnimationPlayer.class;
        VarHandle pending = Game.field(ap, "pzb$pending", boolean.class);
        VarHandle dt = Game.field(ap, "pzb$dt", float.class);
        MethodHandle bones = Game.method(ap, "pzb$bones", MethodType.methodType(void.class, float.class));
        if (pending == null || dt == null || bones == null) {
            guard.fail(new IllegalStateException("animBonesParallel: no pzb$ members"));
            return;
        }
        access = new Access() {
            public boolean eligible(Object p) {
                AnimationPlayer a = (AnimationPlayer) p;
                return a.parentPlayer == null && a.getRagdollController() == null && !a.isRecording()
                    && a.getIsoGameCharacter() instanceof zombie.characters.IsoZombie;
            }
            public boolean pending(Object p) { return (boolean) pending.get((AnimationPlayer) p); }
            public void pending(Object p, boolean v) { pending.set((AnimationPlayer) p, v); }
            public boolean claim(Object p) { return pending.compareAndSet((AnimationPlayer) p, true, false); }
            public float dt(Object p) { return (float) dt.get((AnimationPlayer) p); }
            public void dt(Object p, float v) { dt.set((AnimationPlayer) p, v); }
            public void bones(Object p, float dt) throws Throwable { bones.invoke((AnimationPlayer) p, dt); }
            public void failed(Object p, Throwable t) { zombie.core.logger.ExceptionLogger.logException(t); }
        };
    }

    /** MovingObjectUpdateScheduler.postupdate entry, game thread. Never throws: it runs in advice. */
    public static void begin() {
        try {
            if (want && access == null && "on".equals(FastTransform.status.get("animBonesParallel"))) bind();
            owner = Thread.currentThread();
            collecting = guard.on && access != null && FrameBatch.guard.on;
        } catch (Throwable t) { collecting = false; guard.fail(t); }
    }

    public static boolean defer(Object p, float dt) {
        Access a = access;
        if (!collecting || Thread.currentThread() != owner || a == null) return false;
        try {
            if (!a.eligible(p)) return false;
            if (a.pending(p)) touch(p);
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

    public static void touch(Object p) {
        Access a = access;
        if (a == null || Thread.currentThread() != owner) return;
        try {
            if (!a.pending(p)) return;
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

    private static void runOne(Object p) {
        try {
            Access a = access;
            if (a == null || !a.claim(p)) return;   // two queue entries for one player: only one worker runs it
            a.bones(p, a.dt(p));
        } catch (Throwable t) {
            errors.add(new Failure(p, t));
        }
    }

    public static void flush() {
        collecting = false;
        if (count == 0) return;
        batches++;
        Throwable problem = null;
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

    static String status() {
        return String.format(Locale.ROOT, "animBonesParallel: %d deferred, %d forced early, %d batches", deferred, forced, batches);
    }

    static void resetForTest() {
        Arrays.fill(queue, 0, count, null);
        count = 0;
        errors.clear();
        deferred = forced = batches = 0;
        collecting = false;
        owner = null;
    }
}

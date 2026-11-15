package pzbutter;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class AnimBatch {
    /** How AnimBatch reaches one player. The real one uses handles on AnimationPlayer; tests use a fake. */
    interface Access {
        boolean eligible(Object p);
        boolean pending(Object p);
        void pending(Object p, boolean v);
        float dt(Object p);
        void dt(Object p, float v);
        void bones(Object p, float dt) throws Throwable;
        void failed(Object p, Throwable t);
    }

    static final Guard guard = new Guard("animBonesParallel");
    static volatile Access access;
    static long deferred, forced, batches;

    private static Object[] queue = new Object[256];
    private static int count;
    private static boolean collecting;
    private static Thread owner;
    private static final ConcurrentLinkedQueue<Failure> errors = new ConcurrentLinkedQueue<>();

    private record Failure(Object p, Throwable t) {}

    static void begin() {
        owner = Thread.currentThread();
        collecting = guard.on && access != null && FrameBatch.guard.on;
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
            if (a == null || !a.pending(p)) return;
            a.pending(p, false);
            a.bones(p, a.dt(p));
        } catch (Throwable t) {
            errors.add(new Failure(p, t));
        }
    }

    static void flush() {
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
        return String.format(Locale.ROOT, "[PZButter] animBonesParallel: %d deferred, %d forced early, %d batches", deferred, forced, batches);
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

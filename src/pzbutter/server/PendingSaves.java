package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.StampedLock;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoChunk;

/**
 * pendingSaveIndex: before the server reads a chunk's file it looks through the whole queue of chunks still to be saved, under that
 * queue's lock, for each of a cell's 64 chunks. This counts the queued saves per chunk in a primitive open-addressed table with an
 * O(1) empty fast path and optimistic lock-free reads; a chunk without one is not looked for. The count goes up before the save is
 * queued and down only when the game releases the finished save, so it is never too low.
 */
@On(Threads.Kind.ANY)
public final class PendingSaves {
    private PendingSaves() {}

    public static final Guard guard = Guard.auto("pendingSaveIndex");
    private static final LongAdder WORK = Work.counter("pendingSaveIndex");

    private static final int INIT = 256;
    private static final StampedLock LOCK = new StampedLock();
    private static final AtomicInteger total = new AtomicInteger();
    private static long[] keys = new long[INIT];
    private static int[] counts = new int[INIT];
    private static int mask = INIT - 1, used;

    static { WorldExit.join("pendingSaveIndex", PendingSaves::reset); }

    private static long key(int wx, int wy) { return (long) wx << 32 | wy & 0xFFFFFFFFL; }
    private static int mix(long k) { return (int) (k * 0x9E3779B97F4A7C15L >>> 32); }

    static void add(int wx, int wy) {
        total.incrementAndGet();   // rises BEFORE the entry is visible so none() is never false-positive
        long k = key(wx, wy);
        long st = LOCK.writeLock();
        try {
            if (used >= (keys.length >> 1)) grow();
            long[] ks = keys;
            int[] cs = counts;
            int m = mask, s = mix(k) & m;
            while (cs[s] != 0 && ks[s] != k) s = (s + 1) & m;
            if (cs[s] == 0) { ks[s] = k; cs[s] = 1; used++; }
            else cs[s]++;
        } finally { LOCK.unlockWrite(st); }
    }

    static void done(int wx, int wy) {
        long k = key(wx, wy);
        boolean dec = false;
        long st = LOCK.writeLock();
        try {
            long[] ks = keys;
            int[] cs = counts;
            int m = mask, s = mix(k) & m;
            while (cs[s] != 0) {
                if (ks[s] == k) {
                    dec = true;
                    if (--cs[s] == 0) deleteAt(s);
                    break;
                }
                s = (s + 1) & m;
            }
        } finally { LOCK.unlockWrite(st); }
        if (dec) total.decrementAndGet();
    }

    private static void deleteAt(int slot) {
        long[] ks = keys;
        int[] cs = counts;
        int m = mask, hole = slot, next = (hole + 1) & m;
        while (cs[next] != 0) {
            int home = mix(ks[next]) & m;
            if (((next - home) & m) >= ((next - hole) & m)) {
                ks[hole] = ks[next];
                cs[hole] = cs[next];
                hole = next;
            }
            next = (next + 1) & m;
        }
        cs[hole] = 0;
        used--;
    }

    private static void grow() {
        long[] oldK = keys;
        int[] oldC = counts;
        int ncap = oldK.length << 1, nm = ncap - 1;
        long[] nk = new long[ncap];
        int[] nc = new int[ncap];
        for (int i = 0; i < oldK.length; i++) {
            int c = oldC[i];
            if (c == 0) continue;
            long k = oldK[i];
            int s = mix(k) & nm;
            while (nc[s] != 0) s = (s + 1) & nm;
            nk[s] = k;
            nc[s] = c;
        }
        keys = nk;
        counts = nc;
        mask = nm;
    }

    /** Nothing is queued for this chunk. Zero-allocation empty fast path + lock-free optimistic read. */
    static boolean none(int wx, int wy) {
        if (total.get() == 0) return true;
        long k = key(wx, wy);
        long st = LOCK.tryOptimisticRead();
        if (st != 0L) {
            long[] ks = keys;
            int[] cs = counts;
            int m = ks.length - 1;
            if (cs.length == ks.length) {
                boolean found = false;
                int s = mix(k) & m, probes = 0;
                while (probes++ <= m) {
                    int c = cs[s];
                    if (c == 0) break;
                    if (ks[s] == k) { found = true; break; }
                    s = (s + 1) & m;
                }
                if (LOCK.validate(st)) return !found;
            }
        }
        long rs = LOCK.readLock();
        try {
            long[] ks = keys;
            int[] cs = counts;
            int m = mask, s = mix(k) & m;
            while (cs[s] != 0) {
                if (ks[s] == k) return false;
                s = (s + 1) & m;
            }
            return true;
        } finally { LOCK.unlockRead(rs); }
    }

    static void reset() {
        long st = LOCK.writeLock();
        try {
            Arrays.fill(counts, 0);
            used = 0;
            total.set(0);
        } finally { LOCK.unlockWrite(st); }
    }

    private static final ClassValue<MethodHandle[]> PLACES = new ClassValue<>() {
        @Override protected MethodHandle[] computeValue(Class<?> c) {
            MethodType t = MethodType.methodType(int.class);
            MethodType obj = MethodType.methodType(int.class, Object.class);
            return new MethodHandle[] { Game.method(c, "wx", t).asType(obj), Game.method(c, "wy", t).asType(obj) };
        }
    };

    static void released(Object task) {
        if (guard.on) try {
            MethodHandle[] h = PLACES.get(task.getClass());
            done((int) h[0].invokeExact(task), (int) h[1].invokeExact(task));
        } catch (Throwable t) { guard.fail(t); }
    }

    private static final String THREAD = "zombie.network.ServerChunkLoader$SaveChunkThread";

    @Patch(className = THREAD, methodName = "addUnloadedJob")
    @Uses({"pendingSaveIndex"})
    public static class Unloaded {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) IsoChunk c) { PendingSaves.queue(c); }
    }

    @Patch(className = THREAD, methodName = "addLoadedJob")
    @Uses({"pendingSaveIndex"})
    public static class Loaded {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) IsoChunk c) { PendingSaves.queue(c); }
    }

    @Guarded(value = "guard", check = true)
    public static void queue(IsoChunk c) { add(c.wx, c.wy); }

    @Patch(className = THREAD, methodName = "getPendingChunkData")
    @Uses({"pendingSaveIndex"})
    public static class Find {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int wx, @Patch.Argument(1) int wy) { return PendingSaves.skip(wx, wy); }
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(int wx, int wy) {
        boolean none = none(wx, wy);
        if (none) WORK.increment();
        return none;
    }

    @Patch(className = "zombie.network.ServerChunkLoader$SaveUnloadedTask", methodName = "release")
    @Uses({"pendingSaveIndex"})
    public static class UnloadedDone {
        @Patch.OnEnter   // by now the save is done and off the queue; after release() the chunk may already be another one
        public static void enter(@Patch.This Object task) { PendingSaves.release(task); }
    }

    @Patch(className = "zombie.network.ServerChunkLoader$SaveLoadedTask", methodName = "release")
    @Uses({"pendingSaveIndex"})
    public static class LoadedDone {
        @Patch.OnEnter   // by now the save is done and off the queue; after release() the chunk may already be another one
        public static void enter(@Patch.This Object task) { PendingSaves.release(task); }
    }

    public static void release(Object task) { released(task); }
}

package pzbutter;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoChunk;

/**
 * pendingSaveIndex: before the server reads a chunk's file it looks through the whole queue of chunks still to be saved, under that
 * queue's lock, for each of a cell's 64 chunks. This counts the queued saves per chunk; a chunk without one is not looked for. The
 * count goes up before the save is queued and down only when the game releases the finished save, so it is never too low: a chunk that is
 * counted is looked for as the game does. A save that failed stays counted, which costs a look and nothing else.
 */
@On(Threads.Kind.ANY)
public final class PendingSaves {
    private PendingSaves() {}

    public static final Guard guard = new Guard("pendingSaveIndex");
    private static final LongAdder WORK = Work.counter("pendingSaveIndex");
    private static final ConcurrentHashMap<Long, Integer> queued = new ConcurrentHashMap<>();

    /** From the server's start on or not at all: switched on later the count would miss what is queued already. */
    static void init() { guard.arm(); }

    private static long key(int wx, int wy) { return (long) wx << 32 | wy & 0xFFFFFFFFL; }

    static void add(int wx, int wy) { queued.merge(key(wx, wy), 1, Integer::sum); }

    static void done(int wx, int wy) { queued.computeIfPresent(key(wx, wy), (k, n) -> n > 1 ? n - 1 : null); }

    /** Nothing is queued for this chunk. */
    static boolean none(int wx, int wy) { return !queued.containsKey(key(wx, wy)); }

    static void reset() { queued.clear(); }

    private static final ConcurrentHashMap<Class<?>, java.lang.invoke.MethodHandle[]> places = new ConcurrentHashMap<>();

    private static int place(Object task, int which) throws Throwable {
        java.lang.invoke.MethodHandle[] h = places.computeIfAbsent(task.getClass(), c -> new java.lang.invoke.MethodHandle[] {
            Game.method(c, "wx", java.lang.invoke.MethodType.methodType(int.class)).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class)),
            Game.method(c, "wy", java.lang.invoke.MethodType.methodType(int.class)).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class))});
        return (int) h[which].invokeExact(task);
    }

    static void released(Object task) {
        if (guard.on) try { done(place(task, 0), place(task, 1)); } catch (Throwable t) { guard.fail(t); }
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

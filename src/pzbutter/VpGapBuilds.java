package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.List;

/**
 * C-360: Viewpoint's queued chunk builds run in the idle gap after a game update instead of inside it. Viewpoint updates the game 30 times a second and
 * parks the game thread in between; its queue may take up to 9 ms of an update (1 ms while it is behind). In most full-list drives of 2026-12-24 to 12-26, 70-84 % of the
 * updates were followed by at least 3 ms of parking (median 10-15 ms).
 *
 * Nothing runs at the same time as anything else: the same thread calls Viewpoint's own buildQueued, with the same queue and the same budget, a few ms later.
 * The game world cannot change in between, because only the next update changes it. A queue is held only when a long enough gap is expected; when the gap does
 * not come, Viewpoint queues the same levels again at the next update (they are still marked) and builds them there, as it always did.
 *
 * Held (off) until a drive has shown the gain: {@code overrides=+vp.gapBuilds}.
 */
public final class VpGapBuilds {
    private VpGapBuilds() {}

    public static final AddonGate gate = Addons.vpGap("gapBuilds");
    static final long MIN_GAP_NS = 3_000_000L, STALE_NS = 200_000_000L, SAY_NS = 30_000_000_000L;

    // the game thread only
    private static boolean serving;
    private static long gap;                    // the wait Viewpoint asked for first after the last update; 0: it asked for none
    private static long at;                     // how far into the last update the queue came up
    private static int held, player;            // levels in the held queue
    private static long heldAt, budget, slowest;
    private static long inPlaceStart, lastInPlaceNs;   // time spent building in-place on the prior update so hysteresis cannot latch
    static long served, missed, tooShort, empty, builtNs;   // updates: built in the gap, held without a gap, gap too short to hold, nothing queued
    private static long saidAt;

    /** Viewpoint's private parts, looked up on first use. */
    private static final class H {
        static final VarHandle QUEUED, QUEUE, BUILDS, STEP_START, LEVEL, CHUNK, DIRTY;
        static final MethodHandle BUILD;
        static {
            try {
                Class<?> b = AddonGate.cls("viewpoint.world.ChunkBuilds"), q = AddonGate.cls("viewpoint.world.ChunkBuilds$Queued"),
                         l = AddonGate.cls("viewpoint.world.ChunkCache$Level"), t = AddonGate.cls("viewpoint.game.FixedTick");
                MethodHandles.Lookup me = MethodHandles.lookup(), in = MethodHandles.privateLookupIn(b, me), of = MethodHandles.privateLookupIn(q, me);
                QUEUED = in.findStaticVarHandle(b, "queued", int.class);
                QUEUE = in.findStaticVarHandle(b, "queue", java.util.ArrayList.class);
                BUILDS = in.findStaticVarHandle(b, "builds", int.class);
                BUILD = in.findStatic(b, "buildQueued", MethodType.methodType(void.class, long.class, int.class, zombie.iso.IsoCell.class, long.class));
                STEP_START = MethodHandles.privateLookupIn(t, me).findStaticVarHandle(t, "stepStart", long.class);
                LEVEL = of.findVarHandle(q, "l", l);
                CHUNK = of.findVarHandle(q, "chunk", zombie.iso.IsoChunk.class);
                DIRTY = MethodHandles.privateLookupIn(l, me).findVarHandle(l, "dirty", boolean.class);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** The gap must fit two of the slowest recent builds: a build that has started is finished. */
    static long need(long slowest) { return Math.max(MIN_GAP_NS, 2 * slowest); }

    /** The gap to expect: the last one, less what this update took longer to get here. */
    static long expected(long gap, long at, long atNow) { return gap == 0 ? 0 : gap + at - atNow; }

    /** @Patch.OnEnter from ChunkBuilds.buildQueued(deadline, player, cell, now). True: skip, the gap after this update builds them. */
    public static boolean hold(long deadline, int who) {
        if (!gate.on || serving) return false;
        long now = System.nanoTime(), atNow = now - (long) H.STEP_START.get();
        long prevInPlace = lastInPlaceNs;
        lastInPlaceNs = 0;
        inPlaceStart = 0;
        long expect = expected(gap, at, atNow);
        if (gap > 0) expect += prevInPlace;
        held = 0;                               // the queue was refilled since; what the last gap did not build is in it again
        gap = 0;
        at = atNow;
        if (now - saidAt > SAY_NS) say(now);
        if (slowest > 0) slowest -= slowest >>> 5;
        int n = (int) H.QUEUED.get();
        if (n == 0) { empty++; return false; }
        if (expect < need(slowest)) { tooShort++; inPlaceStart = now; return false; }
        player = who;
        heldAt = now;
        budget = Math.max(0, deadline - now);
        held = n;
        H.QUEUED.set(0);
        return true;
    }

    /** @Patch.OnExit from ChunkBuilds.buildQueued: records in-place build cost when hold() declined. */
    public static void afterBuild() {
        if (inPlaceStart != 0) {
            lastInPlaceNs = Math.max(0L, System.nanoTime() - inPlaceStart);
            inPlaceStart = 0;
        }
    }

    /** @Patch.OnEnter from FixedTick.park(ns until the next update). True: the time went into building, do not park on top of it. */
    public static boolean onPark(long ns) {
        if (!gate.on) return false;
        if (gap == 0) gap = Math.max(1, ns);
        int n = held;
        if (n == 0) return false;
        held = 0;
        long now = System.nanoTime(), need = need(slowest);
        zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
        if (ns < need || now - heldAt > STALE_NS || cell == null || (int) H.QUEUED.get() != 0) {
            missed++;
            return false;
        }
        int before = (int) H.BUILDS.get();
        serving = true;
        try {
            H.QUEUED.set(n);
            H.BUILD.invokeExact(now + Math.min(budget, ns - need / 2), player, cell, now);
        } catch (Throwable t) {
            again(n);
            gate.fail(t);
        } finally { serving = false; }
        long took = System.nanoTime() - now;
        int built = (int) H.BUILDS.get() - before;
        if (built > 0) slowest = Math.max(took / built, slowest);
        builtNs += took;
        served++;
        return true;
    }

    /** Every 30 s: a test drive ends without a World Exit. */
    private static void say(long now) {
        if (saidAt != 0) Log.say("gapBuilds: " + served + " updates built in the gap (" + builtNs / 1_000_000 + " ms), " + missed + " held but no gap came, "
            + tooShort + " gap too short to hold, " + empty + " nothing queued");
        saidAt = now;
    }

    /** A build threw: its level is marked again, so that the next update meets the same error where Viewpoint handles it. */
    private static void again(int n) {
        List<?> queue = (List<?>) H.QUEUE.get();
        for (int i = 0; i < n; i++) {
            Object q = queue.get(i), level = H.LEVEL.get(q);
            if (level != null) H.DIRTY.set(level, true);
            H.LEVEL.set(q, null);
            H.CHUNK.set(q, null);
        }
        H.QUEUED.set(0);
    }
}

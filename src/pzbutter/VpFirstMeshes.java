package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.Iterator;

/**
 * Viewpoint builds the waiting chunk levels in one order: those in view before the others, then by distance to the place the player reaches next. A level
 * that shows nothing yet waits among the refreshes of levels that already show something. Here it goes before them, within its own group; the order inside
 * each kind, the budget and the build stay Viewpoint's. Levels out of view are queued by Viewpoint itself while its mesh memory has room.
 * Held (off) until a drive has shown the gain: {@code overrides=+vp.firstMeshes}.
 * With frameLog on it also counts, on or off, how long a new level in view waits and how many are missing; each line is about the 10 s since the last one.
 */
public final class VpFirstMeshes {
    private VpFirstMeshes() {}

    public static final AddonGate gate = Addons.vpGap("firstMeshes");
    /** Viewpoint adds this to the squared distance of a level out of view; a squared distance in view is at most some 30,000. */
    static final float OUT_OF_VIEW = 1e7f, FIRST = 1e6f;
    static final float NEAR = 32 * 32;                  // squared distance to the place reached next
    static final long LATE_NS = 100_000_000L, GONE_NS = 3_000_000_000L, SAY_NS = 10_000_000_000L;

    private static final class H {
        static final VarHandle DATA;
        static {
            try {
                Class<?> l = AddonGate.cls("viewpoint.world.ChunkCache$Level");
                DATA = MethodHandles.privateLookupIn(l, MethodHandles.lookup()).findVarHandle(l, "data", AddonGate.cls("viewpoint.render.ChunkMeshData"));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** @Patch.OnEnter from ChunkBuilds.queue(level, chunk, z, modelsNear, priority): the priority, lowest first. */
    public static float order(Object level, float priority) {
        boolean count = Settings.frameLog;
        if (!gate.on && !count) return priority;
        boolean first = (Object) H.DATA.get(level) == null;
        if (count && first && priority < OUT_OF_VIEW) counts().wanted(level, priority < NEAR, System.nanoTime());
        return first && gate.on ? priority - FIRST : priority;
    }

    /** @Patch.OnEnter from ChunkBuilds.buildQueued: once an update, after the walk that queues. */
    public static void update() {
        if (!Settings.frameLog || VpGapBuilds.serving) return;
        long now = System.nanoTime();
        counts().update(now);
        if (saidAt == 0) saidAt = now;
        if (now - saidAt < SAY_NS) return;
        saidAt = now;
        for (int i = 0; i < 2; i++) if (COUNTS[i].updates > 0) { Log.say("firstMeshes " + (i == 0 ? "off: " : "on: ") + COUNTS[i]); COUNTS[i].next(); }
    }

    // the game thread only
    static final Counts[] COUNTS = {new Counts(), new Counts()};
    private static long saidAt;
    static { WorldExit.join("modViewpoint", () -> { for (Counts c : COUNTS) c.waiting.clear(); }).holds(() -> COUNTS[0].waiting.size() + COUNTS[1].waiting.size()); }

    private static Counts counts() {
        int i = gate.on ? 1 : 0;
        COUNTS[1 - i].waiting.clear();                  // the switch was turned: what waited under the other order counts for neither
        return COUNTS[i];
    }

    static final class Counts {
        private static final class Wait { long since, seen; boolean near; }
        final IdentityHashMap<Object, Wait> waiting = new IdentityHashMap<>();
        final int[] waits = new int[101], nearWaits = new int[101];      // by 50 ms; the last one: 5 s and more
        long lateSum, nearSum;                          // levels missing for over 0.1 s, summed over the updates
        int updates, missing, nearMissing, gone;        // updates; those with a level (a near one) missing for over 0.1 s; levels that left before they showed

        void wanted(Object level, boolean near, long now) {
            Wait w = waiting.get(level);
            if (w == null) { waiting.put(level, w = new Wait()); w.since = now; }
            w.seen = now;
            w.near |= near;
        }

        void update(long now) {
            updates++;
            int late = 0, nearLate = 0;
            for (Iterator<java.util.Map.Entry<Object, Wait>> it = waiting.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                Wait w = e.getValue();
                long ns = now - w.since;
                if ((Object) H.DATA.get(e.getKey()) != null) {
                    int b = (int) Math.min(100, ns / 50_000_000L);
                    waits[b]++;
                    if (w.near) nearWaits[b]++;
                    it.remove();
                } else if (now - w.seen > GONE_NS) {
                    gone++;
                    it.remove();
                } else if (ns > LATE_NS) {
                    late++;
                    if (w.near) nearLate++;
                }
            }
            lateSum += late;
            nearSum += nearLate;
            if (late > 0) missing++;
            if (nearLate > 0) nearMissing++;
        }

        /** The next 10 s count from zero; what waits goes on waiting. */
        void next() {
            java.util.Arrays.fill(waits, 0);
            java.util.Arrays.fill(nearWaits, 0);
            lateSum = nearSum = 0;
            updates = missing = nearMissing = gone = 0;
        }

        /** The wait in ms that p percent of the levels stayed under. */
        static int under(int[] waits, int p) {
            int n = 0, sum = 0;
            for (int w : waits) n += w;
            for (int i = 0; i < waits.length; i++) if ((sum += waits[i]) * 100L >= (long) n * p && n > 0) return (i + 1) * 50;
            return 0;
        }

        private String tenth(long sum) { long t = updates == 0 ? 0 : (sum * 10 + updates / 2) / updates; return t / 10 + "." + t % 10; }

        private static String text(int[] w) {
            int n = 0;
            for (int x : w) n += x;
            return n + " levels, half under " + under(w, 50) + " ms, 90 % under " + under(w, 90) + " ms, all under " + under(w, 100) + " ms";
        }

        @Override public String toString() {
            return "new in view " + text(waits) + "; near " + text(nearWaits) + "; missing for over 100 ms in " + missing + " of " + updates + " updates, near "
                + nearMissing + "; missing at a time " + tenth(lateSum) + ", near " + tenth(nearSum) + "; " + gone + " left unseen";
        }
    }
}

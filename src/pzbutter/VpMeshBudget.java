package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * ZF 12.1 (C-263): Viewpoint's {@code ChunkBuilds.installCooked(long)} drains every cooked chunk mesh in one frame, with no limit, while the build
 * stage ({@code buildQueued}) has a budget. Advice cannot redirect the poll inside the method, so the limit is applied to what the method can see:
 * before it runs, every cooked mesh is moved to a private line (oldest first) and only as many go back to Viewpoint's queue as fit the budget,
 * counted from the measured time per install. The rest wait for later frames, in order. Budget per frame: 5 ms with 48 or more waiting, else 3 ms;
 * at least one mesh per frame. Whatever is not drained is installed as before by the same method, so nothing about a mesh changes except when.
 * Held (off): {@code overrides=+vp.meshBudget}; the A/B decides (frame p99 while chunks stream in).
 */
@Uses({"modViewpoint"})
@On(Threads.Kind.ANY)
public final class VpMeshBudget {
    private VpMeshBudget() {}

    public static final AddonGate GATE = AddonGate.held(Addons.VP, "meshBudget");

    static final long SMALL_NS = 3_000_000L, BIG_NS = 5_000_000L;
    static final int BIG_AT = 48;
    static final ArrayDeque<Object> held = new ArrayDeque<>();
    /** Smoothed time of one install; the first guess is a millisecond. */
    static double avgNs = 1_000_000;
    private static long t0;
    private static int given;
    private static ConcurrentLinkedQueue<Object> queue;

    /** Meshes held back for a later frame go back to Viewpoint, which drops its own with the world. */
    static { WorldExit.join("modViewpoint", () -> { if (queue != null) shape(queue, held, avgNs, true); }).off(() -> GATE.off("world exit")).holds(held::size).beforeToo(); }
    private static boolean tried;
    /** Frames that left meshes waiting, and meshes installed, for the log line. */
    static long deferredFrames, installed;
    private static long maxNs;
    private static int maxPending;
    private static final Window report = new Window(30_000);

    /** The line for one 30 s window, or null when no mesh was installed. */
    static String line(long jobs, long deferred, long maxNs, int maxPending) {
        return jobs == 0 ? null : "mesh drain jobs=" + jobs + " deferred_frames=" + deferred + " max_ms="
            + String.format(java.util.Locale.ROOT, "%.1f", maxNs / 1e6) + " max_pending=" + maxPending;
    }

    /** Moves everything to {@code held}, hands back as many as {@code avg} allows in {@code budgetNs}; returns how many went back. */
    static int shape(ConcurrentLinkedQueue<Object> q, ArrayDeque<Object> held, double avg, boolean all) {
        if (held.isEmpty() && q.isEmpty()) return 0;
        Object o;
        while ((o = q.poll()) != null) held.add(o);
        int size = held.size();
        if (size == 0) return 0;
        int n = all ? size : (int) Math.min(size, Math.max(1, (size >= BIG_AT ? BIG_NS : SMALL_NS) / Math.max(avg, 1)));   // 0 when nothing waits
        for (int i = 0; i < n; i++) q.add(held.poll());
        return n;
    }

    @SuppressWarnings("unchecked")
    private static ConcurrentLinkedQueue<Object> queue() {
        if (!tried) {
            tried = true;
            try {
                VarHandle vh = AddonGate.staticField(AddonGate.cls("viewpoint.world.ChunkBuilds"), "COOKED", ConcurrentLinkedQueue.class);
                queue = (ConcurrentLinkedQueue<Object>) vh.get();
            } catch (Throwable t) { GATE.fail(t); }
        }
        return queue;
    }

    public static void before() {
        try {
            ConcurrentLinkedQueue<Object> q = queue();
            if (q == null) return;
            if (!GATE.on) { if (!held.isEmpty()) shape(q, held, avgNs, true); given = 0; return; }   // switched off while meshes wait: give them all back
            if (held.isEmpty() && q.isEmpty()) { given = 0; return; }
            given = shape(q, held, avgNs, false);
            if (given == 0) return;
            maxPending = Math.max(maxPending, given + held.size());
            if (!held.isEmpty()) deferredFrames++;
            t0 = System.nanoTime();
        } catch (Throwable t) { GATE.fail(t); given = 0; }
    }

    public static void after() {
        try {
            if (given > 0) {
                long ns = System.nanoTime() - t0;
                avgNs = avgNs * 0.8 + ns / (double) given * 0.2;
                installed += given;
                given = 0;
                maxNs = Math.max(maxNs, ns);
            }
            if (GATE.on && installed > 0 && report.due(System.currentTimeMillis()) >= 0) {
                String line = line(installed, deferredFrames, maxNs, maxPending);
                if (line != null) Log.say(line);
                installed = deferredFrames = maxNs = 0;
                maxPending = 0;
            }
        } catch (Throwable t) { GATE.fail(t); }
    }

    @Patch(className = "viewpoint.world.ChunkBuilds", methodName = "installCooked")
    public static class Install {
        @Patch.OnEnter
        public static void enter() { VpMeshBudget.before(); }

        @Patch.OnExit
        public static void exit() { VpMeshBudget.after(); }
    }
}

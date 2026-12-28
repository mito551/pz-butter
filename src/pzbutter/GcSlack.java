package pzbutter;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.Arrays;

/**
 * gcSlack (inspired by PZO): Java collects its young objects when their area is full, wherever in a frame that happens. At a frame cap this
 * starts the collection in the time left over before the next step: when the area is nearly full, or two fifths full, it is filled with
 * throwaway arrays, because Java has no call for a small collection. Whether pause and filling fit is SlackWork's test. Game thread.
 */
final class GcSlack implements SlackWork.Producer {
    static final Guard guard = new Guard("gcSlack");
    static { FrameEnd.join(guard, now -> onFrame()); }

    static final GcSlack PRODUCER = new GcSlack();
    private static final long MB = 1 << 20, MOST = 80 * MB;
    private static final String EDEN = "G1 Eden Space";

    private static MemoryPoolMXBean eden;
    private static com.sun.management.GarbageCollectorMXBean young;
    private static long region = MB, collections = -1, used, ranFrame = -1;
    private static long capacity;                 // how full the area was when a collection came; 0 until one was seen
    private static double perStep = MB, nsPerByte = 0.15;
    private static final SlackWork.Cost PAUSE = new SlackWork.Cost();
    private static final long[] full = new long[5];
    private static int seen, misses;
    private static byte[] sink;                   // written, so the compiler keeps the allocation
    static long own, others;

    static void init() {
        guard.on = false;
        if (!Settings.flag("gcSlack")) return;
        if (!SlackWork.guard.on) { Log.say("gcSlack off: it needs slackWork"); return; }
        if (!beans()) { Log.say("gcSlack off: it needs Java's G1 collector"); return; }
        guard.on = true;
        WorldExit.join("gcSlack", GcSlack::report);
    }

    static boolean beans() {
        eden = null;
        young = null;
        for (var p : ManagementFactory.getMemoryPoolMXBeans()) if (p.getName().equals(EDEN)) eden = p;
        for (var g : ManagementFactory.getGarbageCollectorMXBeans())
            if (g.getName().equals("G1 Young Generation") && g instanceof com.sun.management.GarbageCollectorMXBean b) young = b;
        if (eden == null || young == null) return false;
        region = Long.parseLong(ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).getVMOption("G1HeapRegionSize").getValue());
        return true;
    }

    private static void onFrame() {
        if (!guard.on) return;
        if (sample()) others++;
        SlackWork.register(PRODUCER);
    }

    /** Reads how full the area is; true when a collection came since the last call. */
    static boolean sample() {
        long n = young.getCollectionCount(), now = eden.getUsage().getUsed();
        boolean came = n != collections && collections >= 0;
        if (came) {
            var info = young.getLastGcInfo();
            var was = info == null ? null : info.getMemoryUsageBeforeGc().get(EDEN);
            if (was != null) {
                full[seen++ % full.length] = was.getUsed();
                capacity = median(full, Math.min(seen, full.length));
                PAUSE.learn((info.getDuration() + 1) * 1_000_000L);   // whole milliseconds, rounded down
            }
            misses = 0;
        } else if (now >= used) perStep += (now - used - perStep) * 0.05;
        collections = n;
        used = now;
        return came;
    }

    static long median(long[] a, int n) {
        long[] s = Arrays.copyOf(a, n);
        Arrays.sort(s);
        return s[n / 2];
    }

    /** What is missing until a collection, or 0 while none is due: neither within six steps of filling up nor two fifths full, or too much to fill. */
    static long missing(long capacity, long used, long perStep, long region) {
        long left = Math.max(region, capacity - used);
        boolean due = capacity > 0 && (capacity - used <= 6 * perStep + region || used >= capacity * 2 / 5);
        return due && left <= MOST ? left : 0;
    }

    private static long missing() { return missing(capacity, used, (long) perStep, region); }

    public boolean pending() { return guard.on && ranFrame != SlackWork.frame() && missing() > 0; }
    public long nextCostNs() { return PAUSE.estimate() + (long) (missing() * nsPerByte); }
    public int ageFrames() { return 0; }          // never forced: a collection that does not fit comes by itself
    public int maxWaitFrames() { return Integer.MAX_VALUE; }

    public void runOne() {
        ranFrame = SlackWork.frame();
        long most = Math.min(missing() + 16 * region, MOST), start = System.nanoTime(), now = start, done = 0;
        int chunk = (int) Math.min(256 << 10, region / 4);
        boolean came = false, late = false;
        while (!came && !late && done < most) {
            sink = new byte[chunk];
            done += chunk;
            came = young.getCollectionCount() != collections;
            if (!came) {
                now = System.nanoTime();
                late = SlackWork.roomNs(now) < PAUSE.estimate();
            }
        }
        sink = null;
        if (now > start) nsPerByte += ((double) (now - start) / done - nsPerByte) * 0.2;
        if (came) { sample(); own++; return; }
        used = eden.getUsage().getUsed();         // not through sample(): the filling is no step's own allocation
        if (late) return;
        capacity += done;
        if (++misses == 3) { guard.off(); Log.say("gcSlack off: filling the area started no collection three times in a row"); }
    }

    private static void report() {
        if (own + others > 0) Log.say("gcSlack: " + own + " collections in spare time, " + others + " elsewhere");
        own = others = 0;
    }

    @Override public String toString() { return "gcSlack"; }
}

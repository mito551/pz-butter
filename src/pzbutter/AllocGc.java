package pzbutter;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Allocation per thread (OWN 2.5) and GC events (OWN 2.5/2.6). frameEnd runs on the main thread once per frame: one
 * getThreadAllocatedBytes(id) per watched slot, the delta added to the slot's minute sum. GC events arrive on the JVM's notification
 * thread into a lock-free queue and are drained by the telemetry worker.
 */
final class AllocGc {
    private AllocGc() {}

    static final int MAIN = 0, RENDER = 1, LIGHTING = 2, SLOTS = 3;
    static volatile boolean allocAvailable, gcAvailable;

    record GcEvent(String collector, String action, String cause, long startEpochMs, long durationMs) {}

    record Minute(long[] allocBytes, int pauses, long pauseMs, int concurrent, long concurrentMs, long worstPauseMs) {}

    private static com.sun.management.ThreadMXBean mx;
    private static final long[] ids = {-1, -1, -1};
    private static final long[] lastBytes = new long[SLOTS];
    private static final long[] total = new long[SLOTS];     // running totals: the main thread writes, drainMinute reads, nothing resets them
    private static final long[] drained = new long[SLOTS];   // the totals at the last drainMinute
    private static final ConcurrentLinkedQueue<GcEvent> queue = new ConcurrentLinkedQueue<>();
    private static final GcEvent[] recent = new GcEvent[256];
    private static int recentN;   // worker thread only (drainMinute and eventsBetween both run there or in tests)
    private static volatile boolean listening;

    static void init() {
        try {
            java.lang.management.ThreadMXBean b = ManagementFactory.getThreadMXBean();
            if (b instanceof com.sun.management.ThreadMXBean t && t.isThreadAllocatedMemorySupported()) {
                if (!t.isThreadAllocatedMemoryEnabled()) t.setThreadAllocatedMemoryEnabled(true);
                mx = t;
                allocAvailable = t.isThreadAllocatedMemoryEnabled();
            }
        } catch (Throwable t) { allocAvailable = false; }
        if (listening) return;
        try {
            for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                if (!(gc instanceof javax.management.NotificationEmitter e)) continue;
                e.addNotificationListener((n, hb) -> {
                    try {
                        if (deafForTest || !n.getType().equals(com.sun.management.GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION)) return;
                        var info = com.sun.management.GarbageCollectionNotificationInfo.from((javax.management.openmbean.CompositeData) n.getUserData());
                        var gi = info.getGcInfo();
                        onGc(new GcEvent(info.getGcName(), info.getGcAction(), info.getGcCause(), System.currentTimeMillis() - gi.getDuration(), gi.getDuration()));
                    } catch (Throwable ignored) { }
                }, null, null);
                gcAvailable = true;
            }
            listening = gcAvailable;
        } catch (Throwable t) { gcAvailable = false; }
    }

    static void watch(int slot, Thread t) { if (slot >= 0 && slot < SLOTS && t != null) ids[slot] = t.threadId(); }

    /** Bytes the current thread has allocated so far, or -1 when the bean is absent. */
    static long allocated() {
        com.sun.management.ThreadMXBean m = mx;
        if (m == null) { init(); m = mx; }
        if (m == null) return -1;
        try { return m.getThreadAllocatedBytes(Thread.currentThread().threadId()); }
        catch (Throwable t) { return -1; }
    }

    /** Main thread, frame end. One read per watched slot, no allocation. */
    static void frameEnd() {
        com.sun.management.ThreadMXBean m = mx;
        if (m == null) return;   // the level check: init runs only at telemetryLevel light or above
        if (ids[MAIN] < 0) ids[MAIN] = Thread.currentThread().threadId();
        if (ids[RENDER] < 0) { Thread r = PresentLog.renderThread; if (r != null) ids[RENDER] = r.threadId(); }
        for (int i = 0; i < SLOTS; i++) {
            long id = ids[i];
            if (id < 0) continue;
            long b = m.getThreadAllocatedBytes(id);
            if (b < 0) continue;
            long last = lastBytes[i];
            if (last != 0 && b >= last) total[i] += b - last;
            lastBytes[i] = b;
        }
    }

    static volatile boolean deafForTest;   // a test that counts its own events: the JVM's real collections stay out

    /** Listener side. */
    static void onGc(GcEvent e) { queue.add(e); }

    static boolean isPause(GcEvent e) {
        return e.action().contains("end of minor GC") || e.action().contains("end of major GC") || e.collector().contains("Pauses");
    }

    // the minute's GC sums, filled by take() from whichever caller drains the queue first
    private static int pauses, conc;
    private static long pauseMs, concMs, worst;

    /** Moves the queued events into the minute's sums and the recent ring. Callers hold the class lock. */
    private static void take() {
        for (GcEvent e; (e = queue.poll()) != null; ) {
            if (isPause(e)) { pauses++; pauseMs += e.durationMs(); worst = Math.max(worst, e.durationMs()); }
            else { conc++; concMs += e.durationMs(); }
            recent[recentN++ & 255] = e;
        }
    }

    /** Sums and clears the minute: allocation per slot and the GC events that arrived. */
    static synchronized Minute drainMinute() {
        long[] a = new long[SLOTS];
        for (int i = 0; i < SLOTS; i++) { long t = total[i]; a[i] = t - drained[i]; drained[i] = t; }
        take();
        Minute m = new Minute(a, pauses, pauseMs, conc, concMs, worst);
        pauses = conc = 0;
        pauseMs = concMs = worst = 0;
        return m;
    }

    /** The recent events (up to 256) that overlap [startEpochMs, endEpochMs], for 24c's gc span. Their minute counts stay for drainMinute. */
    static synchronized List<GcEvent> eventsBetween(long startEpochMs, long endEpochMs) {
        take();
        List<GcEvent> out = new ArrayList<>();
        for (GcEvent e : recent) if (e != null && e.startEpochMs() <= endEpochMs && e.startEpochMs() + e.durationMs() >= startEpochMs) out.add(e);
        return out;
    }

    static synchronized void resetForTest() {
        java.util.Arrays.fill(total, 0);
        java.util.Arrays.fill(drained, 0);
        java.util.Arrays.fill(lastBytes, 0);
        java.util.Arrays.fill(ids, -1);
        queue.clear();
        java.util.Arrays.fill(recent, null);
        recentN = 0;
        pauses = conc = 0;
        pauseMs = concMs = worst = 0;
        if (mx == null) init();
    }
}

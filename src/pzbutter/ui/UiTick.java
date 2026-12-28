package pzbutter;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * uiTickStagger (SPEC 3.9): the game runs every window's Lua update in the same frame, once per 100 ms
 * (UIManager.doTick), which makes a periodic spike. Here each top-level window gets its own phase within the
 * 100 ms (the n-th window seen: n * 37 mod 100 ms) and its update runs when its own slot comes round, so the
 * windows' updates spread over the frames. Each window still updates once per 100 ms. Main thread only.
 */
final class UiTick {
    static final long PERIOD_MS = 100;
    static volatile boolean on;

    private static final WeakHashMap<Object, long[]> windows = new WeakHashMap<>();   // {phase, last slot, nextTickMs}
    // Weak front cache using WeakReference.refersTo (JVM intrinsic): zero expungeStaleEntries() on hit, GC-safe for closed windows.
    @SuppressWarnings("unchecked")
    private static final WeakReference<Object>[] fcKey = new WeakReference[32];
    private static final long[][] fcVal = new long[32][];
    private static int seen;

    private UiTick() {}

    static void init() { on = Settings.flag("uiTickStagger"); UiPatches.tickGuard.on = on; }

    /** Should this window run its 10 Hz update now? */
    static boolean decide(Object window, long nowMs) {
        int slotIdx = (System.identityHashCode(window) * 0x9E3779B9) >>> 27;
        WeakReference<Object> ref = fcKey[slotIdx];
        long[] w = (ref != null && ref.refersTo(window)) ? fcVal[slotIdx] : null;
        if (w == null) {
            w = windows.get(window);
            if (w == null) {   // a new window starts in its current slot and first ticks when the next one comes, as stock
                long phase = (seen++ * 37L) % PERIOD_MS;
                long s = Math.floorDiv(nowMs - phase, PERIOD_MS);
                w = new long[] { phase, s, (s + 1L) * PERIOD_MS + phase };
                windows.put(window, w);
                fcKey[slotIdx] = new WeakReference<>(window);
                fcVal[slotIdx] = w;
                return false;
            }
            fcKey[slotIdx] = new WeakReference<>(window);
            fcVal[slotIdx] = w;
        }
        // Fast path: 90% of frames stay in the same 100 ms slot (1 comparison, zero floorDiv).
        if (nowMs < w[2] && nowMs >= w[2] - PERIOD_MS) return false;
        long slot = Math.floorDiv(nowMs - w[0], PERIOD_MS);
        if (slot == w[1]) return false;
        w[1] = slot;
        w[2] = (slot + 1L) * PERIOD_MS + w[0];
        return true;
    }

    static int size() { return windows.size(); }

    static void reset() {
        windows.clear();
        java.util.Arrays.fill(fcKey, null);
        java.util.Arrays.fill(fcVal, null);
        seen = 0;
    }
}

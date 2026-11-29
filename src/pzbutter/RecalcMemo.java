package pzbutter;

public final class RecalcMemo {
    private RecalcMemo() {}

    public static final Guard guard = new Guard("handoffRecalcFast");

    public static volatile long recalcRun;
    public static volatile long recalcSkipped;

    /** Active only inside loadInMainThread on the thread that entered; a nested call keeps the window, another thread's call is ignored. */
    private static volatile boolean active;
    private static volatile Thread owner;
    private static int depth;   // owner thread only

    // identity table, square -> the room id it was last recomputed with in this window: open addressing, no box per square
    private static Object[] keys = new Object[2048];
    private static long[] rooms = new long[2048];
    private static int size;

    /** True when the square's last room id in this window is roomId; records it otherwise. */
    private static boolean seen(Object square, long roomId) {
        int mask = keys.length - 1, i = System.identityHashCode(square) & mask;
        for (Object k; (k = keys[i]) != null; i = (i + 1) & mask) {
            if (k != square) continue;
            if (rooms[i] == roomId) return true;
            rooms[i] = roomId;
            return false;
        }
        keys[i] = square;
        rooms[i] = roomId;
        if (++size * 2 > keys.length) grow();
        return false;
    }

    private static void grow() {
        Object[] oldKeys = keys;
        long[] oldRooms = rooms;
        keys = new Object[oldKeys.length * 2];
        rooms = new long[keys.length];
        size = 0;
        for (int i = 0; i < oldKeys.length; i++) if (oldKeys[i] != null) seen(oldKeys[i], oldRooms[i]);
    }

    private static void forget() {
        if (size == 0) return;
        java.util.Arrays.fill(keys, null);   // also drops the references to the squares
        size = 0;
    }

    static void init() {
        try {
            guard.on = Settings.enabled && Settings.flag("handoffRecalcFast");
        } catch (Throwable t) {
            guard.fail(t);
            guard.on = false;
        }
    }

    /** Synchronized with exit: loadInMainThread also runs on the streamer (Convert/SoftReset jobs) and addJobInstant callers. */
    public static synchronized void enter() {
        if (!guard.on) return;
        try {
            Thread cur = Thread.currentThread();
            if (active) {
                if (cur == owner) depth++;   // nested: keep the window
                return;                      // another thread: not its window
            }
            owner = cur;
            depth = 1;
            active = true;
        } catch (Throwable t) { guard.fail(t); }
    }

    public static synchronized void exit() {
        try {
            if (!active || Thread.currentThread() != owner) return;
            if (--depth > 0) return;
            active = false;
            owner = null;
            forget();
        } catch (Throwable t) { guard.fail(t); }
    }

    public static boolean skip(Object square, long roomId) {
        if (!guard.on) return false;
        if (!active) return false;
        if (Thread.currentThread() != owner) return false;
        try {
            if (seen(square, roomId)) {
                recalcSkipped++;
                return true;
            }
            recalcRun++;
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    static void resetForTest() {
        guard.on = false;
        active = false;
        owner = null;
        depth = 0;
        forget();
        recalcRun = 0;
        recalcSkipped = 0;
    }
}

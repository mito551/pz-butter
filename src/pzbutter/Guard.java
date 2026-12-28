package pzbutter;

/**
 * A feature's on switch and failure count: the 5th failure switches it off with one log line, then runs the trip action.
 * <p>{@link #auto} is the usual form: the guard reads its own key, no startup row needed. {@code new Guard} is held: the feature prepares
 * something first and switches it on itself, from its row in Features (tools/check_arm.py fails on a held guard nothing switches on).
 */
public final class Guard {
    /** Failures in a row that trip a guard or add-on gate for the session. */
    static final int TRIP_FAILS = 5;

    /** Every guard ever built; Features reads it. */
    static final java.util.List<Guard> ALL = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** True once the clashing mods are known ({@link #armAll}); from then on an auto guard reads its key when its class loads. */
    private static volatile boolean ready;

    public final String name;
    public volatile boolean on;
    /** Switches itself on: not the work of the init that happened to load its class. */
    final boolean auto;
    private final Runnable onTrip;
    private final java.util.concurrent.atomic.AtomicInteger failures = new java.util.concurrent.atomic.AtomicInteger();

    public Guard(String name, Runnable onTrip) { this(name, onTrip, false); }

    private Guard(String name, Runnable onTrip, boolean auto) {
        this.name = name;
        this.onTrip = onTrip;
        this.auto = auto;
        ALL.add(this);
    }

    public Guard(String name) { this(name, null); }

    /** A guard that switches itself on: at once, or with {@link #armAll} when its class loaded before that. */
    public static Guard auto(String name) {
        Guard g = new Guard(name, null, true);
        if (ready) g.arm();   // in ALL before this read: armAll sees it, or it sees ready
        return g;
    }

    /** Features row right after ModCompat, which may still switch keys off. */
    static void armAll() {
        ready = true;
        for (Guard g : ALL) if (g.auto) g.arm();
    }

    /** Test seam: auto guards wait again. */
    static void notReady() { ready = false; }

    /** Counts failures from zero again; does not touch {@code on}. */
    public void rearm() { failures.set(0); }

    int failures() { return failures.get(); }

    /** Reads the settings key this guard is named after into {@code on}; the answer honours the master switch, side and forced-off. */
    public boolean arm() {
        assert Keys.BY_NAME.containsKey(name) : "guard " + name + " is not a settings key";
        assert Keys.BY_NAME.get(name).type() == Keys.Type.FLAG : "guard " + name + ": its key is no switch, set on from its value";
        return on = Settings.flag(name);
    }

    /** Switches off the way a trip does: the trip action runs, so the flags it owns follow. Does nothing when already off. */
    synchronized void off() {
        if (!on) return;
        on = false;
        if (onTrip != null) onTrip.run();
    }

    /** A batch task's stop ({@link PostBatch#BAIL}) is not a failure: a hook that catches it on a worker leaves the count alone. */
    public void fail(Throwable t) {
        if (t instanceof PostBatch.Bail) return;
        try {
            int n = failures.incrementAndGet();
            if (n >= TRIP_FAILS) {
                synchronized (this) {
                    if (!on) {   // already off, or a guard that only counts: nothing to switch off, but not silent either
                        if (n == TRIP_FAILS) Log.say(name + ": repeated failures: " + t);
                        return;
                    }
                    Log.say(name + " off after repeated failures: " + t);
                    off();
                }
            }
        } catch (Throwable ignored) { }
    }
}

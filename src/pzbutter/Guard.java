package pzbutter;

/** A feature's on switch and failure count: the 5th failure switches it off with one log line, then runs the trip action. */
public final class Guard {
    /** Failures in a row that trip a guard or add-on gate for the session. */
    static final int TRIP_FAILS = 5;

    /** Every guard ever built; Features reads it. */
    static final java.util.List<Guard> ALL = new java.util.concurrent.CopyOnWriteArrayList<>();

    public final String name;
    public volatile boolean on;
    private final Runnable onTrip;
    private final java.util.concurrent.atomic.AtomicInteger failures = new java.util.concurrent.atomic.AtomicInteger();

    public Guard(String name, Runnable onTrip) {
        this.name = name;
        this.onTrip = onTrip;
        ALL.add(this);
    }

    public Guard(String name) { this(name, null); }

    /** Counts failures from zero again; does not touch {@code on}. */
    public void rearm() { failures.set(0); }

    int failures() { return failures.get(); }

    /** Reads the settings key this guard is named after into {@code on}; the answer honours the master switch, side and forced-off. */
    public boolean arm() {
        assert Keys.BY_NAME.containsKey(name) : "guard " + name + " is not a settings key";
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
            if (failures.incrementAndGet() >= TRIP_FAILS) {
                synchronized (this) {
                    if (!on) return;
                    Log.say(name + " off after repeated failures: " + t);
                    off();
                }
            }
        } catch (Throwable ignored) { }
    }
}

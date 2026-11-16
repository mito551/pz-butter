package pzbutter;

/** A feature's on switch and failure count: the 5th failure switches it off with one log line, then runs the trip action. */
public final class Guard {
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

    public void fail(Throwable t) {
        try {
            if (failures.incrementAndGet() >= 5) {
                synchronized (this) {
                    if (!on) return;
                    on = false;
                    Log.say(name + " off after repeated failures: " + t);
                    if (onTrip != null) onTrip.run();
                }
            }
        } catch (Throwable ignored) { }
    }
}

package pzbutter;

/**
 * Plan 38 T12: the once-a-period window every reporter kept for itself. The first call starts it; a call at least
 * {@code period} after the start ends it, restarts it at that call and returns how long it ran. Units are the caller's
 * (ns or ms). Not thread-safe: one owner thread, as each reporter had.
 */
final class Window {
    static final long FIRST = -2, NOT_DUE = -1;

    private final long period;
    private long start;
    private boolean started;

    Window(long period) { this.period = period; }

    /** FIRST on the first call (the window starts now), NOT_DUE before the period is up, else the elapsed time (the window restarts now). */
    long due(long now) {
        if (!started) { started = true; start = now; return FIRST; }
        if (now - start < period) return NOT_DUE;
        long e = now - start;
        start = now;
        return e;
    }

    void reset() { started = false; start = 0; }
}

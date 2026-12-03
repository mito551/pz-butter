package pzbutter;

/**
 * Plan 38 T17: one rung state machine for a feedback control that steps a setting down under load and back up when calm.
 * Load is the caller's (e.g. frame p95 / frame budget), one call per decision (callers decide once a second). Rung 0 is the
 * lightest step (stock). A step down that did not help ({@link #stepFailed}) delays the next one, doubling to a maximum.
 * <p>T18 (2026-12-03): Governor, GpuPstate and PstateGovernor keep their own rules (step verification, double steps, measured
 * slowdown per rung, a calm-frame counter): none replays through this one unchanged. New controls use it (weatherFxAuto).
 */
final class Ladder {
    record Rules(int rungs, double downAbove, double upBelow, int calmSteps, int backoffFirst, int backoffMax) {}

    private final Rules r;
    private int rung, calm, wait, backoff;

    Ladder(Rules r, int start) { this.r = r; this.rung = Math.max(0, Math.min(r.rungs() - 1, start)); }

    /** One decision: over downAbove steps down at once (unless backing off); under upBelow for calmSteps calls steps up. */
    int step(double load) {
        if (wait > 0) wait--;
        if (load > r.downAbove()) {
            calm = 0;
            if (rung < r.rungs() - 1 && wait == 0) rung++;
        } else if (load < r.upBelow()) {
            if (++calm >= r.calmSteps() && rung > 0) { rung--; calm = 0; }
        } else calm = 0;
        return rung;
    }

    /** The last step down did not help: the next one waits backoffFirst calls, doubling up to backoffMax. */
    void stepFailed() {
        backoff = backoff == 0 ? r.backoffFirst() : Math.min(r.backoffMax(), backoff * 2);
        wait = backoff;
    }

    int rung() { return rung; }
}

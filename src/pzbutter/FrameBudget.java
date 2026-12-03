package pzbutter;

/**
 * frameBudgetShared (Plan 38 T22, off; measured before any default): the in-frame work queues (chunk hand-offs, new zombie
 * models, zombie spawns, deferred mod square handlers) also stop for the frame when the next item no longer fits the time
 * left before the frame cap (SlackWork's room: frame start + cap - now - margin). Each queue keeps its own rule and budget;
 * this only adds the shared deadline, so they no longer each assume the whole frame is theirs. Uncapped or off: no limit.
 * The first item of a frame is each caller's to exempt (it already is in each).
 * <p>Plan 38 T13-T15 (2026-12-03): the twelve per-frame consumers keep their own accounting: each resets on its own clock (game
 * frame, render frame, chunk, step) and budgets differently (count, priced time, backlog, stretch, deadline); see the ledger.
 */
final class FrameBudget {
    private FrameBudget() {}

    static final Guard guard = new Guard("frameBudgetShared");

    /** True unless the key is on, the frame is capped, and an item of this mean cost no longer fits before the cap. */
    static boolean allows(long meanCostNs) {
        return !guard.on || !SlackWork.active() || SlackWork.roomNs(System.nanoTime()) >= meanCostNs;
    }
}

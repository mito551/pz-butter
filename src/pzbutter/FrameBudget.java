package pzbutter;
// TODO: Variant rounds (V-031)

/**
 * Shared frame deadline in lanes (Plan 39 C1; was frameBudgetShared, Plan 38 T22). The in-frame work queues stop for the frame
 * when the next item no longer fits the time left before the frame cap (SlackWork's room). Lanes are served in enum order:
 * a lane may take only what is left after the unmet floor of every higher lane that is active (asked or spent this frame or
 * last). Floor = room at frame start / active lanes, so one active lane gets the whole room, and a lane that overspent last
 * frame still has its floor this frame (spent resets each frame; no debt). Uncapped or off: no limit. The first item of a
 * frame is each caller's to exempt.
 */
final class FrameBudget {
    private FrameBudget() {}

    enum Lane { BAKE, LIGHT_REBAKE, CHUNK_HANDOFF, MODEL_ADD, LUA_LOAD, SPAWN }

    static final Guard guard = new Guard("frameBudgetShared");
    private static final int N = Lane.values().length;
    private static final long[] spent = new long[N];
    private static final boolean[] now = new boolean[N], before = new boolean[N];
    private static long roomAtStart;

    /** Once per game frame, from Patches.Frame. */
    static void frameStart(long frameStartNs) {
        for (int i = 0; i < N; i++) { before[i] = now[i]; now[i] = false; spent[i] = 0; }
        roomAtStart = SlackWork.active() ? SlackWork.roomNs(frameStartNs) : 0;
    }

    // TODO: Variant rounds (V-034)
    /** True unless the key is on, the frame is capped, and an item of this cost no longer fits for this lane. */
    static boolean take(Lane l, long estNs) { return take(l, estNs, System.nanoTime()); }

    static boolean take(Lane l, long estNs, long nowNs) {
        now[l.ordinal()] = true;
        if (!guard.on || !SlackWork.active()) return true;
        int active = 0;
        for (int i = 0; i < N; i++) if (now[i] || before[i]) active++;
        long floor = roomAtStart / active, reserved = 0;
        for (int i = 0; i < l.ordinal(); i++) if (now[i] || before[i]) reserved += Math.max(0, floor - spent[i]);
        return SlackWork.roomNs(nowNs) - reserved >= estNs;
    }

    // TODO: Variant rounds (V-034)
    static void spent(Lane l, long ns) { now[l.ordinal()] = true; spent[l.ordinal()] += ns; }

    static void resetForTest() { java.util.Arrays.fill(spent, 0); java.util.Arrays.fill(now, false); java.util.Arrays.fill(before, false); roomAtStart = 0; }
}

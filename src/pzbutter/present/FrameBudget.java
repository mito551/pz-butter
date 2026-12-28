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
    /** 6-bit active masks (N = 6 lanes): eliminates two boolean[] loops and caches roomAtStart / active division. */
    private static int nowMask, beforeMask, activeMask, floorMask = -1;
    private static long roomAtStart, cachedFloor;

    /** Once per game frame, from Patches.Frame. */
    static void frameStart(long frameStartNs) {
        int m = nowMask;
        beforeMask = m;
        activeMask = m;
        nowMask = 0;
        while (m != 0) {
            int i = Integer.numberOfTrailingZeros(m);
            spent[i] = 0;
            m &= m - 1;
        }
        roomAtStart = SlackWork.active() ? SlackWork.roomNs(frameStartNs) : 0;
        floorMask = -1;
    }

    // TODO: Variant rounds (V-034)
    /** True unless the key is on, the frame is capped, and an item of this cost no longer fits for this lane. */
    static boolean take(Lane l, long estNs) { return take(l, estNs, System.nanoTime()); }

    static boolean take(Lane l, long estNs, long nowNs) {
        int ord = l.ordinal();
        int bit = 1 << ord;
        nowMask |= bit;
        int act = activeMask | bit;
        activeMask = act;
        if (!guard.on || !SlackWork.active()) return true;
        int higher = act & (bit - 1);
        long reserved = 0;
        if (higher != 0) {
            long floor;
            if (act == floorMask) {
                floor = cachedFloor;
            } else {
                floor = roomAtStart / Integer.bitCount(act);
                cachedFloor = floor;
                floorMask = act;
            }
            while (higher != 0) {
                int i = Integer.numberOfTrailingZeros(higher);
                long rem = floor - spent[i];
                if (rem > 0) reserved += rem;
                higher &= higher - 1;
            }
        }
        return SlackWork.roomNs(nowNs) - reserved >= estNs;
    }

    // TODO: Variant rounds (V-034)
    static void spent(Lane l, long ns) {
        int ord = l.ordinal();
        int bit = 1 << ord;
        nowMask |= bit;
        activeMask |= bit;
        spent[ord] += ns;
    }

    static void resetForTest() {
        java.util.Arrays.fill(spent, 0);
        nowMask = beforeMask = activeMask = 0;
        floorMask = -1;
        roomAtStart = cachedFloor = 0;
    }
}

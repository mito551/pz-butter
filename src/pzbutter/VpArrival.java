package pzbutter;

/**
 * C-355 arrival boost (held, hidden switch {@code vp.arrivalBoost}): for 10 s after the player first exists in the world and after a jump of more than
 * 100 tiles (teleport, far respawn), Viewpoint's chunk-build budget is at least 4 ms. Only the number buildBudget returns changes, so nothing has to be put
 * back, and a larger value Viewpoint itself chose stays. The far-world worker counts are not touched (Oz reports a crash in that thread).
 */
public final class VpArrival {
    public static final AddonGate gate = Addons.vpGap("arrivalBoost");
    static final long BOOST_NS = 4_000_000L, HOLD_NS = 10_000_000_000L;
    static final float JUMP_TILES = 100f;

    private static long untilNs;
    private static float lastX, lastY;
    private static boolean seen;   // buildBudget runs on the game thread only

    static boolean jumped(float px, float py, float x, float y) { return Math.abs(x - px) + Math.abs(y - py) > JUMP_TILES; }

    /** Raise-only: Viewpoint's own budget, or the boost while it lasts. */
    static long boosted(long ns, long nowNs, long untilNs) { return nowNs < untilNs ? Math.max(ns, BOOST_NS) : ns; }

    /** @Patch.OnExit from ChunkBuilds.buildBudget(int, boolean). */
    public static long onBuildBudget(long ret) {
        if (!gate.on) return ret;
        try {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
            long now = System.nanoTime();
            if (p != null) {
                float x = p.getX(), y = p.getY();
                if (!seen || jumped(lastX, lastY, x, y)) untilNs = now + HOLD_NS;
                seen = true;
                lastX = x;
                lastY = y;
            }
            return boosted(ret, now, untilNs);
        } catch (Throwable t) { gate.fail(t); return ret; }
    }
}

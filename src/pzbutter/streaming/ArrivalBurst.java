package pzbutter;

/**
 * arrivalCatchupBurst (O3): after the first sight of the player in a world, or a jump of 40 tiles or more, map pieces are
 * joined without pacing and a few more chunk redraws run a frame, until the join queue was empty on two looks 250 ms apart,
 * 45 s passed, or the player is in a vehicle or aiming.
 */
final class ArrivalBurst {
    private ArrivalBurst() {}

    static final Guard guard = Guard.auto("arrivalCatchupBurst");
    static final float JUMP_TILES = 40f;
    static final long POLL_MS = 250, MAX_MS = 45_000;
    static final int EXTRA_BAKES = 4;
    static boolean active;

    private static float lastX, lastY;
    private static boolean seen;
    private static long startMs, pollMs;
    private static int quiet;

    static void reset() { active = seen = false; quiet = 0; }

    static void sample(float x, float y, boolean busy, int queued, long nowMs) {
        if (!seen || Math.abs(x - lastX) >= JUMP_TILES || Math.abs(y - lastY) >= JUMP_TILES) {
            active = true;
            Log.say("arrivalCatchupBurst: unpaced joins after an arrival or a jump");
            startMs = pollMs = nowMs;
            quiet = 0;
        }
        seen = true;
        lastX = x;
        lastY = y;
        if (!active) return;
        if (busy || nowMs - startMs >= MAX_MS) { active = false; return; }
        if (nowMs - pollMs < POLL_MS) return;
        pollMs = nowMs;
        quiet = queued == 0 ? quiet + 1 : 0;
        if (quiet >= 2) active = false;
    }

    /** FrameClock.end, game thread, only while the guard is on. No player: the world was left. */
    static void frameEnd() {
        try {
            var p = zombie.characters.IsoPlayer.players[0];
            if (p == null) { reset(); return; }
            sample(p.getX(), p.getY(), p.getVehicle() != null || p.isAiming(), ChunkPacer.lastQueueDepth, System.currentTimeMillis());
        } catch (Throwable t) {
            active = false;
            guard.fail(t);
        }
    }
}

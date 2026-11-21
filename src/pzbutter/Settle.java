package pzbutter;

/** The auto settle rule: measure when the frame time is stable and the chunk queue is empty. */
final class Settle {
    private Settle() {}

    static final int WAIT = 0;
    static final int SETTLED = 1;
    static final int TIMEOUT = 2;
    static final double STABLE_SECONDS = 5;
    static final double TIMEOUT_SECONDS = 60;

    static boolean stable(FrameWindow.Stats fiveSeconds) {
        return fiveSeconds.frames() >= 30 && fiveSeconds.p99Ms() < 1.5 * fiveSeconds.p50Ms();
    }

    /** Pure: the caller counts the stable seconds and resets them on an unstable second. */
    static int step(boolean chunkQueueEmpty, boolean stable, double secondsStable, double secondsWaiting) {
        if (chunkQueueEmpty && stable && secondsStable >= STABLE_SECONDS) return SETTLED;
        if (secondsWaiting >= TIMEOUT_SECONDS) return TIMEOUT;
        return WAIT;
    }
}

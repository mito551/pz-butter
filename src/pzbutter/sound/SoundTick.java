package pzbutter;

/**
 * Plan 4 sound: the soundTickHz gate (one shared gate per frame for ambience and zombie sound parameters) and the
 * emitterIdleSkip decision. Main thread only.
 */
final class SoundTick {
    static boolean on;              // soundTickHz > 0 with the master switch (main thread; cleared when tickGuard trips)
    static volatile boolean idle;   // emitterIdleSkip with the master switch
    static volatile boolean lazy;   // emitterLazyPosition: a skipped zombie's sound is positioned when it starts
    static volatile boolean playHookSeen;   // the sound-start hook has run: only then is positioning left to it

    private static int hz;
    private static int intervalMs;
    private static final long NEVER = Long.MIN_VALUE;
    /**
     * Split memo frames: on the 2000/frame hot path skipFrame == FrameClock.frameNo is checked without touching
     * forcer (forceBegin temporarily clears skipFrame to NEVER so forced calls always fall through to slowSkip).
     */
    static long skipFrame = NEVER;
    static long openFrame = NEVER;
    private static long savedSkipFrame = NEVER;
    private static long lastOpenMs = NEVER;

    private SoundTick() {}

    static void init() {
        hz = Settings.num("soundTickHz");
        intervalMs = hz > 0 ? 1000 / hz - 1 : -1;
        on = Settings.enabled && hz > 0;
        idle = Settings.flag("emitterIdleSkip");
        lazy = idle && Settings.flag("emitterLazyPosition");
        SoundPatches.tickGuard.on = on;
        SoundPatches.idleGuard.on = idle;
    }

    /** Test hook: a fresh gate at this rate. */
    static void resetForTest(int rate) {
        hz = rate;
        intervalMs = rate > 0 ? 1000 / rate - 1 : -1;
        skipFrame = NEVER;
        openFrame = NEVER;
        savedSkipFrame = NEVER;
        lastOpenMs = NEVER;
    }

    static long nowMs() { return System.currentTimeMillis(); }

    /** -1 if the frame is undecided, else 1 open / 0 closed. */
    static int memo(long frameNo) {
        if (frameNo == skipFrame) return 0;
        if (frameNo == openFrame) return 1;
        return -1;
    }

    /**
     * Should the shared gate open this frame? Decided once per frame: later calls in the same frame repeat the first
     * answer. Open when at least 1000/hz - 1 ms (integer division) passed since it last opened, so 60 fps never skips.
     */
    static boolean gateOpen(long frameNo, long nowMs) {
        if (frameNo == skipFrame) return false;
        if (frameNo == openFrame) return true;
        boolean open = hz <= 0 || lastOpenMs == NEVER || nowMs < lastOpenMs || nowMs - lastOpenMs >= intervalMs;   // a clock step back reopens
        if (open) {
            lastOpenMs = nowMs;
            openFrame = frameNo;
        } else {
            skipFrame = frameNo;
        }
        return open;
    }

    /** Slow branch of skipTick: entered once per frame boundary, when open, or during a forced update. */
    static boolean slowSkip(long f) {
        if (!SoundPatches.tickGuard.on) return false;
        Thread fc = forcer;
        if (fc != null) {
            if (fc == Thread.currentThread()) return false;
            if (f == savedSkipFrame) return true;
        }
        if (f == openFrame) return false;
        long now = System.currentTimeMillis();
        boolean open = hz <= 0 || lastOpenMs == NEVER || now < lastOpenMs || now - lastOpenMs >= intervalMs;
        if (open) {
            lastOpenMs = now;
            openFrame = f;
            return false;
        }
        if (fc == null) skipFrame = f;
        else savedSkipFrame = f;
        return true;
    }

    /** The thread inside a forced parameter update (I1): its own calls to the tick gate pass, other threads still skip. */
    private static volatile Thread forcer;

    /** A zombie with a sound queued takes its parameter update for real when the tick gate is on. */
    static boolean forceParams(boolean tickOn, boolean isZombie, boolean hasSoundsToStart) {
        return tickOn && isZombie && hasSoundsToStart;
    }

    static void forceBegin() {
        savedSkipFrame = skipFrame;
        skipFrame = NEVER;
        forcer = Thread.currentThread();
    }

    static void forceEnd() {
        forcer = null;
        skipFrame = savedSkipFrame;
    }

    /** True inside this thread's forced update (one volatile read when no update is forced). */
    static boolean forcing() {
        Thread f = forcer;
        return f != null && f == Thread.currentThread();
    }

    /** Is a skipped zombie's sound source still moved with it on every update? */
    static boolean positionSkipped() { return !(lazy && playHookSeen); }

    /** Skip a character's sound work this update? Only silent zombies: a queued or playing sound takes the full path. */
    static boolean skipEmitter(boolean isZombie, boolean emitterClear) {
        return isZombie && emitterClear;
    }
}

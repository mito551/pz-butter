package pzbutter;

/** sleepCheckMemo: IsoPlayer.allPlayersAsleep() is worked out once per frame, on the thread that stored it. */
public final class SleepMemo {
    private SleepMemo() {}

    private static boolean value;
    private static long frame;
    private static Thread thread;

    /** -1: ask the game; 0 or 1: the answer already worked out this frame. */
    public static int cached() {
        if (!FrameClock.on || Thread.currentThread() != thread || frame != FrameClock.frameNo) return -1;
        return value ? 1 : 0;
    }

    public static void store(boolean v) {
        value = v; frame = FrameClock.frameNo; thread = Thread.currentThread();
    }
}

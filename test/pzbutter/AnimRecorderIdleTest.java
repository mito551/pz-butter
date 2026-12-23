package pzbutter;

/** animRecorderIdle: idle until the recorder is used. */
public final class AnimRecorderIdleTest {
    private AnimRecorderIdleTest() {}

    public static void run() {
        boolean was = AnimRecorderIdle.guard.on;
        try {
            AnimRecorderIdle.resetForTest();
            AnimRecorderIdle.guard.on = true;
            assert AnimRecorderIdle.idle() : "nobody used the recorder";
            AnimRecorderIdle.guard.on = false;
            assert !AnimRecorderIdle.idle() : "off: the game answers";
            AnimRecorderIdle.guard.on = true;
            AnimRecorderIdle.used();
            assert !AnimRecorderIdle.idle() : "used once: the game answers from then on";
        } finally { AnimRecorderIdle.resetForTest(); AnimRecorderIdle.guard.on = was; }
    }
}

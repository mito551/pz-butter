package pzbutter;

/** C-497: a start in which ZombieBuddy skipped the early part is told to the player once. */
public final class LateNoticeTest {
    private LateNoticeTest() {}

    public static void run() {
        Main.noteStart(true, true, false);
        assert !Main.lateNotice() : "the early part ran";
        Main.noteStart(false, false, false);
        assert !Main.lateNotice() : "switched off: nothing is missing";
        Main.noteStart(true, false, true);
        assert !Main.lateNotice() : "a test run must not wait on a dialog";
        Main.noteStart(true, false, false);
        assert Main.lateNotice() && !Main.lateNotice() : "once";
    }
}

package pzbutter;

/** O2: silence counts from the screen's start or the last chunk, and only while something is asked for. Run with -ea. */
final class JoinStallTest {
    private JoinStallTest() {}

    static void run() {
        assert JoinStall.stalled(4_999, 0, 0, true) == 0;
        assert JoinStall.stalled(5_000, 0, 0, true) == 5;
        assert JoinStall.stalled(9_000, 0, 6_000, true) == 0 : "a chunk 3 s ago";
        assert JoinStall.stalled(20_000, 12_000, 6_000, true) == 8 : "a chunk before this screen";
        assert JoinStall.stalled(60_000, 0, 0, false) == 0 : "nothing asked";
    }
}

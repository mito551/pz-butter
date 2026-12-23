package pzbutter;

/** O1: only a client of a server that does not check skips. Run with -ea. */
final class LuaChecksumSkipTest {
    private LuaChecksumSkipTest() {}

    static void run() {
        assert LuaChecksumSkip.decide(true, true, false);
        assert !LuaChecksumSkip.decide(false, true, false) : "off";
        assert !LuaChecksumSkip.decide(true, false, false) : "single player and server";
        assert !LuaChecksumSkip.decide(true, true, true) : "the server checks";
    }
}

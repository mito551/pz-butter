package pzbutter;

/** serverQuitFast: the wait, and the rewrite. */
public final class ServerQuitFastTest {
    private ServerQuitFastTest() {}

    public static void run() {
        assert ServerQuitFast.waitFor(5000, 0) == 0 : "nobody there: no wait";
        assert ServerQuitFast.waitFor(5000, 3) == 1000 : "players get a second";
        assert ServerQuitFast.waitFor(5000, -1) == 5000 : "count unknown: stock";
        assert ServerQuitFast.waitFor(500, 3) == 500 : "never longer than the game";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = ServerQuitFast.rewrite(FastTest.bytes(ServerQuitFast.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

package pzbutter;

/** fakeDeadFirst: the early answer fits the game class. */
public final class FakeDeadTest {
    private FakeDeadTest() {}

    public static void run() {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = FakeDead.rewrite(FastTest.bytes(FakeDead.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

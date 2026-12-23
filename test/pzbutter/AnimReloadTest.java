package pzbutter;

/** animReloadOnce: what stays loaded, and the rewrite. */
public final class AnimReloadTest {
    private AnimReloadTest() {}

    public static void run() throws Exception {
        assert AnimReload.skip(true, true, true) : "loaded, first refresh, its thread";
        assert !AnimReload.skip(false, true, true) && !AnimReload.skip(true, false, true) && !AnimReload.skip(true, true, false) : "everything else reloads";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = AnimReload.rewrite(FastTest.bytes(AnimReload.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
    }
}

package pzbutter;

/** zoneOutfitFallback: the rewrite fits the game class. */
public final class ZoneOutfitTest {
    private ZoneOutfitTest() {}

    public static void run() {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = ZoneOutfit.rewrite(FastTest.bytes(ZoneOutfit.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

package pzbutter;

/** modDataSaveGrow: the sizes, and the rewrite. */
public final class ModDataGrowTest {
    private ModDataGrowTest() {}

    public static void run() {
        boolean was = ModDataGrow.guard.on;
        try {
            ModDataGrow.guard.on = true;
            assert ModDataGrow.next(1 << 20, 524288) == 1572864 : "small: at least the game's step";
            assert ModDataGrow.next(8 << 20, 524288) == 12582912 : "large: by half";
            assert ModDataGrow.next(2_000_000_000, 524288) == 2147483583 : "never past what an array can hold";
            assert ModDataGrow.first(4 << 20) == 5242880 && ModDataGrow.first(0) == -1 : "the first save starts above the loaded size";
            ModDataGrow.guard.on = false;
            assert ModDataGrow.next(8 << 20, 524288) == 8912896 && ModDataGrow.first(4 << 20) == -1 : "off: stock";
        } finally { ModDataGrow.guard.on = was; }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = ModDataGrow.rewrite(FastTest.bytes(ModDataGrow.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

package pzbutter;

/** nativeMemTrim: when it runs, and the native call. */
public final class NativeTrimTest {
    private NativeTrimTest() {}

    public static void run() {
        NativeTrim.resetForTest();
        try {
            assert "main menu".equals(NativeTrim.due(1_000)) && NativeTrim.due(2_000) == null : "once at the menu";
            NativeTrim.worldStart(10_000);
            assert NativeTrim.due(11_000) == null : "not while the world settles";
            assert "world loaded".equals(NativeTrim.due(18_000)) && NativeTrim.due(19_000) == null : "once after a world load";
            NativeTrim.worldExit();
            assert "main menu".equals(NativeTrim.due(30_000)) : "and at the menu again";
        } finally { NativeTrim.resetForTest(); }
        if (System.getProperty("os.name").toLowerCase().contains("linux")) {
            int r = NativeTrim.trim();
            assert r == 0 || r == 1 : "malloc_trim answers 0 or 1, got " + r;
            assert NativeTrim.rssMb() > 0 : "resident memory is readable";
        }
    }
}

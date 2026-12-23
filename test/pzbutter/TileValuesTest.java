package pzbutter;

/** tilePropertySet: answers as the list, and the rewrite. */
public final class TileValuesTest {
    private TileValuesTest() {}

    public static void run() throws Exception {
        boolean was = TileValues.guard.on;
        try {
            TileValues.guard.on = true;
            java.util.ArrayList<String> l = new java.util.ArrayList<>();
            for (int i = 0; i < 40; i++) {
                String v = "v" + i % 25;
                boolean had = l.contains(v);
                assert TileValues.contains(l, v) == had : "same answer as the list for " + v;
                if (!had) TileValues.add(l, v);
            }
            l.add("direct");
            assert TileValues.contains(l, "direct") && !TileValues.contains(l, "none") && l.size() == 26 : "a value added past us is found";
            TileValues.done();
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] out = TileValues.rewrite(FastTest.bytes(TileValues.CLS + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
        } finally { TileValues.guard.on = was; }
    }
}

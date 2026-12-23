package pzbutter;

/** luaPairsEmpty: the shared iterator, and the rewrite. */
public final class EmptyPairsTest {
    private EmptyPairsTest() {}

    public static void run() throws Exception {
        boolean was = EmptyPairs.guard.on;
        try {
            EmptyPairs.guard.on = true;
            java.util.Map<Object, Object> m = new java.util.LinkedHashMap<>();
            var it = EmptyPairs.of(m);
            assert it != null && it == EmptyPairs.of(new java.util.HashMap<>()) : "one object for all empty tables";
            m.put("k", 1);
            assert EmptyPairs.of(m) == null : "a filled table gets the game's own";
            assert !it.advance() && it.getKey() == null && it.getValue() == null && it.call(null, 0) == 0 : "and the shared one stays at the end";
            EmptyPairs.guard.on = false;
            assert EmptyPairs.of(new java.util.HashMap<>()) == null : "off: stock";
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] out = EmptyPairs.rewrite(FastTest.bytes(EmptyPairs.CLS + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
        } finally { EmptyPairs.guard.on = was; }
    }
}

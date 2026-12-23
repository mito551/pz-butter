package pzbutter;

/** knownRecipesIndex: the indexed list answers as the plain one, and the game class takes it. */
public final class KnownRecipesTest {
    private KnownRecipesTest() {}

    public static void run() {
        boolean was = KnownRecipes.guard.on;
        try {
            KnownRecipes.guard.on = true;
            java.util.List<String> l = KnownRecipes.wrap(new java.util.ArrayList<>(java.util.List.of("a", "b")));
            assert l instanceof KahluaRuntime.IndexList && l.equals(java.util.List.of("a", "b")) : "same elements, same order: " + l;
            assert l.contains("a") && !l.contains("c") && !l.contains(null) : "answers as the plain list";
            l.add("c");
            assert l.contains("c") : "a learned recipe is known at once";
            l.remove("a");
            assert !l.contains("a") : "a removed one is not";
            KnownRecipes.guard.on = false;
            java.util.List<String> plain = new java.util.ArrayList<>();
            assert KnownRecipes.wrap(plain) == plain : "off: the game's own list";
        } finally { KnownRecipes.guard.on = was; }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = KnownRecipes.rewrite(FastTest.bytes(KnownRecipes.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

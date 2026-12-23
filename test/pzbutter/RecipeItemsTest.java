package pzbutter;

/** recipeItemLists: the filter, and the rewrite. */
public final class RecipeItemsTest {
    private RecipeItemsTest() {}

    public static void run() throws Exception {
        assert RecipeItems.filter(java.util.List.of(1, 2, 3, 4), i -> i % 2 == 0).equals(java.util.List.of(2, 4)) : "matches only, same order";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = RecipeItems.rewrite(FastTest.bytes(RecipeItems.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
    }
}

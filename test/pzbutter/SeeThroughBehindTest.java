package pzbutter;

/** translucentCharacterGate (C-189): which see-through tiles a character is behind. */
final class SeeThroughBehindTest {
    private SeeThroughBehindTest() {}

    static void run() {
        var c = new SeeThroughBehind.LongSet();
        c.add(SeeThroughBehind.key(10, 10, 0));
        check(SeeThroughBehind.behind(c, 10, 10, 0), "the character's own square");
        check(SeeThroughBehind.behind(c, 12, 12, 0) && SeeThroughBehind.behind(c, 11, 10, 0) && SeeThroughBehind.behind(c, 10, 12, 0), "up to two squares toward the camera");
        check(!SeeThroughBehind.behind(c, 13, 10, 0) && !SeeThroughBehind.behind(c, 10, 13, 0), "three squares away is not behind");
        check(!SeeThroughBehind.behind(c, 9, 10, 0) && !SeeThroughBehind.behind(c, 10, 9, 0), "a tile further from the camera hides nothing");
        check(!SeeThroughBehind.behind(c, 10, 10, 1) && !SeeThroughBehind.behind(c, 10, 10, -1), "another level");
        check(!SeeThroughBehind.behind(new SeeThroughBehind.LongSet(), 10, 10, 0), "nobody");
        check(SeeThroughBehind.key(-5, 3, 2) != SeeThroughBehind.key(3, -5, 2) && SeeThroughBehind.key(1, 2, 3) != SeeThroughBehind.key(1, 2, 4), "keys differ");
        check(TranslucentBake.bakeable(TranslucentBake.TRANS, false, false) && !TranslucentBake.bakeable(TranslucentBake.TRANS | TranslucentBake.CHAR_BEHIND, false, false), "a character behind keeps the tile per frame");
        for (int i = 0; i < 3000; i++) check(c.add(SeeThroughBehind.key(i % 50 - 25, i / 50, 1)), "new");   // grows on the way
        for (int i = 0; i < 3000; i++) check(!c.add(SeeThroughBehind.key(i % 50 - 25, i / 50, 1)) && !c.contains(SeeThroughBehind.key(i % 50 - 25, i / 50, 2)), "each once");
        check(c.contains(SeeThroughBehind.key(10, 10, 0)) && c.size == 3001, "nothing lost");
        c.clear();
        check(c.isEmpty() && !c.contains(SeeThroughBehind.key(10, 10, 0)), "empty again");
        System.out.println("ok seeThroughBehind");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

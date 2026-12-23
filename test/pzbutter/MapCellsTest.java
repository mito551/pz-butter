package pzbutter;

/** mapCollisionFast: the slots, and the rewrite. */
public final class MapCellsTest {
    private MapCellsTest() {}

    public static void run() throws Exception {
        java.util.Set<Integer> s = new java.util.HashSet<>();
        for (int x = 7; x < 9; x++) for (int y = -1; y < 1; y++) s.add(MapCells.slot(x, y));
        assert s.equals(java.util.Set.of(0, 1, 2, 3)) : "four neighbours, four slots: " + s;
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = MapCells.rewrite(FastTest.bytes(MapCells.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
    }
}

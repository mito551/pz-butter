package pzbutter;

/** serverCellsAhead: which areas a fast car's range reaches in four seconds. */
public final class CellsAheadTest {
    private CellsAheadTest() {}

    public static void run() {
        long[] out = new long[9];
        assert CellsAhead.path(100, 100, 13, 0, 72, out) == 0 : "47 km/h is not fast";
        assert CellsAhead.path(100, 100, 0, 0, 72, out) == 0 && CellsAhead.path(100, 100, Float.NaN, 0, 72, out) == 0;

        // 100 km/h east from tile 100 with a range of 72: the edge goes from 172 to 283
        int n = CellsAhead.path(100, 100, 27.8f, 0, 72, out);
        assert n == 3 && out[0] == CellsAhead.cell(2, 1) && out[1] == CellsAhead.cell(3, 1) && out[2] == CellsAhead.cell(4, 1) : n;
        // north-west over the zero line: negative areas round down
        n = CellsAhead.path(10, 10, -27.8f, -27.8f, 72, out);
        assert out[0] == CellsAhead.cell(-1, -1) && out[n - 1] == CellsAhead.cell(-3, -3) : n;
        assert (int) (out[0] >> 32) == -1 && (int) out[0] == -1 : "unpacks as it was packed";

        // on the way nothing is skipped: at the fastest car's speed neighbours in the list are neighbours on the map
        n = CellsAhead.path(0, 32, 69, 0, 72, out);
        for (int i = 1; i < n; i++) assert (int) (out[i] >> 32) - (int) (out[i - 1] >> 32) == 1;
    }
}

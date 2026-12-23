package pzbutter;

import zombie.iso.IsoGridSquare;

/** recalcOnce: a square counts as read only inside one call, for its owner thread, within the 27 squares around the centre. */
public final class RecalcOnceTest {
    private RecalcOnceTest() {}

    public static void run() throws Exception {
        boolean was = RecalcOnce.guard.on;
        RecalcOnce.guard.on = true;
        try {
            IsoGridSquare c = at(10, 10, 1), n = at(9, 11, 0), far = at(12, 10, 1), twin = at(9, 11, 0);
            assert !RecalcOnce.skip(c) && !RecalcOnce.skip(c) : "no call runs";
            boolean in = RecalcOnce.enter(c);
            assert in && !RecalcOnce.skip(c) && RecalcOnce.skip(c) && RecalcOnce.skip(c) : "read once, then known";
            assert !RecalcOnce.skip(n) && RecalcOnce.skip(n) : "a neighbour";
            assert !RecalcOnce.skip(twin) && !RecalcOnce.skip(n) : "another square at the same place is not the one that was read";
            assert !RecalcOnce.skip(far) && !RecalcOnce.skip(far) : "outside the 27 squares";
            boolean[] other = new boolean[2];
            Thread t = new Thread(() -> { other[0] = RecalcOnce.enter(c); other[1] = RecalcOnce.skip(c); });
            t.start(); t.join();
            assert !other[0] && !other[1] : "another thread runs as the game does";
            boolean inner = RecalcOnce.enter(n);
            assert inner && !RecalcOnce.skip(c) && !RecalcOnce.skip(c) : "nothing is known inside a nested call";
            RecalcOnce.exit(inner);
            assert !RecalcOnce.skip(c) && RecalcOnce.skip(c) : "after it the outer call starts anew";
            RecalcOnce.exit(in);
            assert !RecalcOnce.skip(c) : "the call is over";
            RecalcOnce.exit(false);
            in = RecalcOnce.enter(n);
            assert in && !RecalcOnce.skip(n) : "a new call knows nothing";
            RecalcOnce.exit(in);
        } finally { RecalcOnce.guard.on = was; }
    }

    private static IsoGridSquare at(int x, int y, int z) { return new IsoGridSquare(null, null, x, y, z); }
}

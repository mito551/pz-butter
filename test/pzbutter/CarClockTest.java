package pzbutter;

/** serverCarClock: which time a driver's message gets. */
public final class CarClockTest {
    private CarClockTest() {}

    public static void run() {
        long[] off = {0};
        assert CarClock.fit(off, 10_000, 10_040) == 10_000 && off[0] == 0 : "clocks agree: untouched";
        assert CarClock.fit(off, 10_000, 10_999) == 10_000 && off[0] == 0 : "inside the game's own limit";

        // the driver's clock runs 90 s ahead: taken off once, then the messages keep their own distances
        assert CarClock.fit(off, 101_000, 11_000) == 11_000 && off[0] == -90_000;
        assert CarClock.fit(off, 101_150, 11_170) == 11_150 && off[0] == -90_000 : "150 ms later, 20 ms later on the way";
        assert CarClock.fit(off, 101_100, 11_190) == 11_100 : "an overtaken message stays the older one, so the game drops it";

        // the clocks agree again
        assert CarClock.fit(off, 12_000, 12_030) == 12_030 && off[0] == 30;
        assert CarClock.fit(off, 12_150, 12_180) == 12_180;
    }
}

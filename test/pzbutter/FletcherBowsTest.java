package pzbutter;

/** modFletcher: the slice is the mod's math.ceil(n * 17 / ms); without a world the mod's own step runs. */
final class FletcherBowsTest {
    static void run() {
        assert FletcherBows.slice(1, 1000) == 1 && FletcherBows.slice(58, 1000) == 1 && FletcherBows.slice(59, 1000) == 2 && FletcherBows.slice(200, 1000) == 4;
        assert FletcherBows.sliceWithout(0, 1000, null) == -1 : "no table";
    }
}

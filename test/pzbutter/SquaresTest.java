package pzbutter;

final class SquaresTest {
    private SquaresTest() {}

    static void run() {
        assert PZButterSquares.MASK_STATIC_MOVERS == 32 && PZButterSquares.MASK_CONTAINER == 64;
        assert PZButterSquares.mask(null) == PZButterSquares.ALL && PZButterSquares.ALL == 127;
        assert PZButterSquares.spriteBits("a") == 0 && PZButterSquares.all() == PZButterSquares.ALL;
        int a = PZButterSquares.spriteSet("t.one", java.util.List.of("a", "b"));
        int b = PZButterSquares.spriteSet("t.two", java.util.List.of("b", 7));
        assert a == 1024 && b == 2048 : a + " " + b;
        assert PZButterSquares.spriteBits("a") == a && PZButterSquares.spriteBits("b") == (a | b) && PZButterSquares.spriteBits("c") == 0;
        assert PZButterSquares.spriteSet("t.one", java.util.List.of("c")) == a : "a name keeps its bit";
        assert PZButterSquares.spriteBits("a") == 0 && PZButterSquares.spriteBits("c") == a && PZButterSquares.spriteBits("b") == b;
        assert PZButterSquares.coordBits(1, 2, 0) == 0;
        assert PZButterSquares.setCoords(java.util.Set.of(PZButterSquares.coordKey(12000, 900, -1))) == PZButterSquares.MASK_COORD;
        assert PZButterSquares.coordBits(12000, 900, -1) == PZButterSquares.MASK_COORD
            && PZButterSquares.coordBits(12000, 900, 0) == 0
            && PZButterSquares.coordBits(900, 12000, -1) == 0;
        assert PZButterSquares.type("barricade") == PZButterSquares.MASK_BARRICADE
            && PZButterSquares.type("fireplace") == PZButterSquares.MASK_FIREPLACE
            && PZButterSquares.type("door") == 0;
        assert PZButterSquares.chunkSquares(null, -1, null) == 0 : "never throws";
        assert PZButterSquares.mask(null)
            == (PZButterSquares.ALL | PZButterSquares.MASK_BARRICADE | PZButterSquares.MASK_FIREPLACE | PZButterSquares.MASK_COORD | a | b)
            : "a failure sets every asked bit";
        PZButterSquares.resetForTest();
    }
}

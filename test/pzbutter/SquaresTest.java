package pzbutter;

final class SquaresTest {
    private SquaresTest() {}

    static void run() {
        assert PZButterSquares.bits(false, false, false, 0, 0) == 0;
        assert PZButterSquares.bits(true, false, false, 0, 0) == PZButterSquares.MASK_DOOR;
        assert PZButterSquares.bits(false, true, false, 0, 0) == PZButterSquares.MASK_WINDOW;
        assert PZButterSquares.bits(false, false, true, 0, 0) == PZButterSquares.MASK_VEHICLE;
        assert PZButterSquares.bits(false, false, false, 1, 0) == PZButterSquares.MASK_WORLD_ITEMS;
        assert PZButterSquares.bits(false, false, false, 0, 3) == PZButterSquares.MASK_SPECIAL;
        assert PZButterSquares.bits(true, true, true, 2, 2)
            == (PZButterSquares.MASK_DOOR | PZButterSquares.MASK_WINDOW | PZButterSquares.MASK_VEHICLE
                | PZButterSquares.MASK_WORLD_ITEMS | PZButterSquares.MASK_SPECIAL);
        assert PZButterSquares.bits(true, false, false, 4, 0) == (PZButterSquares.MASK_DOOR | PZButterSquares.MASK_WORLD_ITEMS);
        assert PZButterSquares.extraBits(true, false, false) == 0;
        assert PZButterSquares.extraBits(true, true, false) == PZButterSquares.MASK_STATIC_MOVERS && PZButterSquares.MASK_STATIC_MOVERS == 32;
        assert PZButterSquares.extraBits(true, false, true) == PZButterSquares.MASK_CONTAINER && PZButterSquares.MASK_CONTAINER == 64;
        assert PZButterSquares.extraBits(true, true, true) == 96;
        assert PZButterSquares.extraBits(false, false, false) == 96 : "key off: both bits on every square";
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

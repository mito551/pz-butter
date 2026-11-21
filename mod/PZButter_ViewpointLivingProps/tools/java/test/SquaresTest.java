package vlpfix;

/** Plan 13 VLP-2: vlpfix.Squares unit test. Run: tools/build_jar.sh test */
public class SquaresTest {
    public static void main(String[] args) {
        assert Squares.isCampfireSprite("camping_01_4");
        assert Squares.isCampfireSprite("camping_01_5");
        assert Squares.isCampfireSprite("camping_01_6");
        assert !Squares.isCampfireSprite("camping_01_7");
        assert !Squares.isCampfireSprite("camping_01_40");
        assert !Squares.isCampfireSprite(null);
        assert !Squares.isCampfireSprite("");
        assert Squares.mask(null) == 3;
        assert Squares.mask("x") == 3;
        System.out.println("SquaresTest: ok");
    }
}

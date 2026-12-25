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
        Keep.reset();
        assert Keep.get("n", true, true, false) == null && Keep.get(null, true, true, true) == null;
        Keep.put("n", true, true, false, true);
        Keep.put("m", true, true, false, false);
        assert Keep.get("n", true, true, false) && !Keep.get("m", true, true, false);
        assert Keep.get("n", true, false, false) == null : "flags are part of the key";
        Keep.put(null, true, true, true, true);   // never throws
        for (int i = 0; i < Keep.MAX + 5; i++) Keep.put("k" + i, false, false, false, true);
        assert Keep.get("k" + (Keep.MAX + 4), false, false, false) : "a full map starts over and keeps the newest";
        System.out.println("SquaresTest: ok");
    }
}

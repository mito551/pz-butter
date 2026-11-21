import zvffix.Num;

/** Plan 21 Task 1: Kahlua number rules. */
public class NumTest {
    public static void main(String[] args) {
        assert Num.luaMod(7, 4) == 3;
        assert Num.luaMod(-7, 4) == -3;          // truncation, not floor
        assert Double.isNaN(Num.luaMod(5, 0));
        assert !(Num.luaMod(120, 0.1 / 0.016) < 1);
        assert Num.luaMod(0, 6.25) < 1;
        assert Num.key(0, 0, 0) == 0x10000010000020L;
        assert Num.key(1, 0, 0) - Num.key(0, 0, 0) == 0x20000000L;
        assert Num.key(0, 1, 0) - Num.key(0, 0, 0) == 0x40L;
        // the Lua formula's value: the same expression in doubles, as the target computes it
        double lua = (-3.0 * 0x20000000) + (7.0 * 0x40) + (-2.0) + 4503599895805984.0;
        assert Num.key(-3, 7, -2) == (long) lua;
        System.out.println("NumTest ok");
    }
}

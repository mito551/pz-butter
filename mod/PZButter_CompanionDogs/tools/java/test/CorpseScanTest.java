import java.util.List;

/** CD-12: the bodies the Lua repair took off a square are exactly the ones to undo in the world. */
public class CorpseScanTest {
    public static void main(String[] args) {
        Object a = new Object(), b = new Object(), c = new Object();
        check(cd.perf.CorpseScan.gone(List.of(a, b, c), List.of(b)).equals(List.of(a, c)), "removed ones");
        check(cd.perf.CorpseScan.gone(List.of(a), List.of(a)).isEmpty(), "nothing removed");
        System.out.println("CorpseScanTest OK");
    }
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

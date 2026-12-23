package pzbutter;

import java.lang.ref.WeakReference;
import zombie.inventory.ItemContainer;

/** carryWeightShare: how long a sum counts, and that both rewrites fit. */
public final class CarryWeightTest {
    private CarryWeightTest() {}

    public static void run() throws Exception {
        ItemContainer a = new ItemContainer(), b = new ItemContainer();
        var s = new CarryWeight.Sum(new WeakReference<>(a), 3, 1_000L, 7f);
        assert CarryWeight.fresh(s, a, 3, 1_000L + CarryWeight.KEEP_NS - 1) : "a young sum counts";
        assert !CarryWeight.fresh(s, a, 3, 1_000L + CarryWeight.KEEP_NS) : "an old one does not";
        assert !CarryWeight.fresh(s, a, 4, 1_001L) && !CarryWeight.fresh(s, b, 3, 1_001L) && !CarryWeight.fresh(null, a, 3, 0) : "nor after a change, nor for another container";
        assert CarryWeight.of(a) == a.getCapacityWeight() : "the game's own number";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        for (String c : new String[] {CarryWeight.MOODLE, CarryWeight.WARMTH}) {
            byte[] out = CarryWeight.rewrite(FastTest.bytes(c + ".class"), cl, c);
            assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits " + c;
        }
    }
}

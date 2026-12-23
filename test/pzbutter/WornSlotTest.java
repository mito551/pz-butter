package pzbutter;

/** wornItemSlotGuard: which calls are skipped. */
public final class WornSlotTest {
    private WornSlotTest() {}

    public static void run() throws Exception {
        assert WornSlot.skip(false, true) : "an item without a slot";
        assert !WornSlot.skip(true, true) && !WornSlot.skip(false, false) && !WornSlot.skip(true, false) : "everything else is stock";
    }
}

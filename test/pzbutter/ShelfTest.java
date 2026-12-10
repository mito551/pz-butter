package pzbutter;

/** Plan 39 C9: the Shelf Contents 3D check and cull gates (the weave test is tools/addon-weave/ShelfWeaveTest.java). */
final class ShelfTest {
    private ShelfTest() {}

    static void run() {
        Addons.SHELF.resetForTest();
        long[] now = {10_000_000_000L};
        var clock = ShelfPatches.clock;
        try {
            ShelfPatches.clock = () -> now[0];
            ShelfPatches.mark();
            assert !ShelfPatches.skipCheck() : "the first call runs";
            assert ShelfPatches.skipCheck() : "nothing changed: skipped";
            ShelfPatches.mark();
            assert !ShelfPatches.skipCheck() && ShelfPatches.skipCheck() : "a change runs it once";
            now[0] += ShelfPatches.BACKSTOP_NS;
            assert !ShelfPatches.skipCheck() : "the backstop runs it after 2 s";
            Addons.SHELF.refresh(false);
            assert !ShelfPatches.skipCheck() && !ShelfPatches.skipCheck() : "switched off: every call runs";
            assert ShelfPatches.CULL_THRESHOLD == 0f : "held: no threshold property, no drops";
            assert ShelfPatches.drop(new Object(), new org.joml.Matrix4f()) == -1 : "off: the add runs";
        } finally {
            ShelfPatches.clock = clock;
            Addons.SHELF.resetForTest();
        }
        System.out.println("[ShelfTest] ok");
    }
}

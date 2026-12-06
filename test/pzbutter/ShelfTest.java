package pzbutter;

/** Plan 39 C9: the Shelf Contents 3D check and cull gates (the weave test is tools/addon-weave/ShelfWeaveTest.java). */
final class ShelfTest {
    private ShelfTest() {}

    static void run() {
        ShelfGateConfig.CFG.resetForTest();
        long[] now = {10_000_000_000L};
        var clock = ShelfCheckGate.clock;
        try {
            ShelfCheckGate.clock = () -> now[0];
            ShelfCheckGate.mark();
            assert !ShelfCheckGate.skip() : "the first call runs";
            assert ShelfCheckGate.skip() : "nothing changed: skipped";
            ShelfCheckGate.mark();
            assert !ShelfCheckGate.skip() && ShelfCheckGate.skip() : "a change runs it once";
            now[0] += ShelfCheckGate.BACKSTOP_NS;
            assert !ShelfCheckGate.skip() : "the backstop runs it after 2 s";
            ShelfGateConfig.CFG.refresh(false);
            assert !ShelfCheckGate.skip() && !ShelfCheckGate.skip() : "switched off: every call runs";
            assert ShelfCullGate.THRESHOLD == 0f : "held: no threshold property, no drops";
            assert ShelfCullGate.drop(new Object(), new org.joml.Matrix4f()) == -1 : "off: the add runs";
        } finally {
            ShelfCheckGate.clock = clock;
            ShelfGateConfig.CFG.resetForTest();
        }
        System.out.println("[ShelfTest] ok");
    }
}

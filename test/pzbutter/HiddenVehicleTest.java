package pzbutter;

/** hiddenVehicleSkip: when a vehicle counts as hidden, and the rewrite. */
public final class HiddenVehicleTest {
    private HiddenVehicleTest() {}

    public static void run() {
        assert HiddenVehicle.hidden(0f, 0f) : "gone and staying gone";
        assert !HiddenVehicle.hidden(0f, 1f) && !HiddenVehicle.hidden(0.01f, 0f) : "fading in, or not gone yet";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = HiddenVehicle.rewrite(FastTest.bytes(HiddenVehicle.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}

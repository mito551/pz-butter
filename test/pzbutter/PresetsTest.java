package pzbutter;

/** O6: every preset key exists and takes its value; auto picks by memory and threads. Run with -ea. */
final class PresetsTest {
    private PresetsTest() {}

    static void run() {
        for (String name : new String[] {"low", "balanced", "fps", "auto"})
            for (var e : Presets.bundle(name).entrySet()) {
                Keys.Key k = Keys.BY_NAME.get(e.getKey());
                assert k != null : name + ": " + e.getKey();
                assert !e.getValue().equals(k.dflt()) : name + " sets the default of " + e.getKey();
                if (k.type() == Keys.Type.NUM) {
                    int v = Integer.parseInt(e.getValue());
                    assert v >= k.min() && v <= k.max() : e.getKey() + "=" + v;
                }
            }
        assert Presets.bundle("off").isEmpty() && Presets.bundle(null).isEmpty() && Presets.bundle("x").isEmpty();
        assert Presets.classify(8192, 16).equals("low") && Presets.classify(32768, 4).equals("low");
        assert Presets.classify(32768, 16).equals("balanced");
    }
}

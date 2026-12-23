package pzbutter;

import java.util.Map;

/** A key switched on by -Dpzbutter.devOn answers true to PZButter.setting, not only to Settings.flag. Run with -ea. */
final class DevOnLuaTest {
    private DevOnLuaTest() {}

    static void run() {
        try {
            Settings.devValuesForTest(Map.of("radioInitCallbacks", "true"));
            assert "true".equals(Settings.uiBoolean("radioInitCallbacks")) : Settings.uiBoolean("radioInitCallbacks");
        } finally {
            Settings.devValuesForTest(Map.of());
        }
    }
}

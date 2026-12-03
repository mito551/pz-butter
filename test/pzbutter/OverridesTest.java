package pzbutter;

import java.util.Map;

/** Plan 38 Task 4: the overrides line, parsed and rendered. */
final class OverridesTest {
    private OverridesTest() {}

    static void run() {
        assert Overrides.parse("+a -b c=8 +b").equals(Map.of("a", "true", "b", "true", "c", "8"));
        assert Overrides.parse("uiRetainExclude=A,B +x").equals(Map.of("uiRetainExclude", "A,B", "x", "true"));   // commas belong to the value
        assert Overrides.render(Overrides.parse("c=8 -b +a")).equals("+a -b c=8");
        assert Overrides.parse("").isEmpty() && Overrides.parse(null).isEmpty();
        assert Overrides.parse("vp.fboRelease=true").get("vp.fboRelease").equals("true");
        assert Overrides.parse("   +x  ").equals(Map.of("x", "true"));
        System.out.println("[OverridesTest] ok");
    }
}

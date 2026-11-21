package pzbutter;

/** devScene=ui / map: the cycle index and the guarded Lua call. */
public final class SceneUiTest {
    private SceneUiTest() {}

    private static void check(String what, boolean ok) {
        if (!ok) throw new AssertionError(what);
    }

    static void run() {
        int n = SceneUi.UI_CYCLE.length;
        check("cycle 0 ms", SceneUi.cycleIndex(0, n) == 0);
        check("cycle 4999 ms", SceneUi.cycleIndex(4999, n) == 0);
        check("cycle 5000 ms", SceneUi.cycleIndex(5000, n) == 1);
        check("cycle 59999 ms", SceneUi.cycleIndex(59999, n) == 11 % n);

        // one call per 5 s step, the view named by the cycle; a throwing call is counted, never rethrown
        java.util.List<String> calls = new java.util.ArrayList<>();
        SceneUi ui = new SceneUi("ui", (fn, args) -> {
            calls.add(args[0] + ":" + args[1]);
            if ("crafting".equals(args[1])) throw new IllegalStateException("boom");
            return new Object[] {Boolean.TRUE, Boolean.TRUE};
        });
        ui.start();
        long t0 = 1000;
        ui.frame(t0);
        ui.frame(t0 + 100);
        ui.frame(t0 + 5000);
        ui.frame(t0 + 10000);
        check("calls " + calls, calls.equals(java.util.List.of("ui:inventory", "ui:crafting", "ui:character")));
        check("one throw counted", ui.failed() == 1);

        // a view the Lua side could not open (false + reason) counts as failed too
        SceneUi bad = new SceneUi("map", (fn, args) -> new Object[] {Boolean.TRUE, Boolean.FALSE, "no map"});
        bad.start();
        bad.frame(0);
        check("false result counted", bad.failed() == 1);
        check("map cycle opens first", SceneUi.MAP_CYCLE[0].equals("open"));
    }
}

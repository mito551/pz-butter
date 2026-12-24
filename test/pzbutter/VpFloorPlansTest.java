package pzbutter;

/** VpFloorPlans: a floor plan is only filled again after a move or a changed layout. */
public final class VpFloorPlansTest {
    public static void run() throws Exception {
        assert !VpFloorPlans.gate.on : "held without its property";
        try {
            fresh();
            Object a = new Object(), b = new Object();
            assert !VpFloorPlans.unchanged(a, 1, 2, 0) && VpFloorPlans.unchanged(a, 1, 2, 0) : "the second frame at one place";
            assert !VpFloorPlans.unchanged(b, 1, 2, 0) && VpFloorPlans.unchanged(b, 1, 2, 0) && VpFloorPlans.unchanged(a, 1, 2, 0) : "each frame has its own plan";
            assert !VpFloorPlans.unchanged(a, 2, 2, 0) && !VpFloorPlans.unchanged(a, 2, 3, 0) && !VpFloorPlans.unchanged(a, 2, 3, 1) && VpFloorPlans.unchanged(a, 2, 3, 1) : "moved";
            VpFloorPlans.bump();
            assert !VpFloorPlans.unchanged(a, 2, 3, 1) && !VpFloorPlans.unchanged(b, 1, 2, 0) : "a wall was built";
            for (int i = 0; i < 9; i++) VpFloorPlans.unchanged(new Object(), 1, 1, 1);
            assert !VpFloorPlans.unchanged(a, 2, 3, 1) : "forgotten, never mistaken";
            VpFloorPlans.gate.on = false;
            assert !VpFloorPlans.unchanged(a, 2, 3, 1);
            VpFloorPlans.reset();
            VpFloorPlans.gate.on = true;
            assert !VpFloorPlans.unchanged(a, 1, 1, 1) && !VpFloorPlans.unchanged(a, 1, 1, 1) : "no change was ever told: LightLayouts has its own code, never skip";
            installedMod();
        } finally { VpFloorPlans.gate.on = false; VpFloorPlans.reset(); }
        System.out.println("VpFloorPlansTest ok");
    }

    private static void fresh() { VpFloorPlans.reset(); VpFloorPlans.gate.on = true; VpFloorPlans.bump(); }

    /** The mod's own LightLayouts, changed in every way it knows; the rewritten copy loop runs into a plan of its own class. */
    static void installedMod() throws Exception {
        if (VpJar.missing("VpFloorPlansTest")) return;
        try (var l = new VpJar.Loader().with(VpFloorPlans.LAYOUTS, VpFloorPlans::rewriteLayouts).with(VpFloorPlans.PLANS, VpFloorPlans::rewritePlans)) {
            Class<?> layouts = l.load(VpFloorPlans.LAYOUTS), level = l.load(VpFloorPlans.LAYOUTS + "$Level");
            var make = level.getConstructor(int.class, int.class, int.class, byte[].class, int[].class, long[].class, int[].class);
            Object one = make.newInstance(3, 4, 0, new byte[64], new int[64], new long[64], new int[64]);
            var i = int.class;
            Object plan = new Object();
            fresh();
            assert !VpFloorPlans.unchanged(plan, 0, 0, 0) && VpFloorPlans.unchanged(plan, 0, 0, 0);
            for (Object[] change : new Object[][] {{VpJar.method(layouts, "put", i, i, i, level), 3, 4, 0, one}, {VpJar.method(layouts, "put", i, i, i, level), 3, 4, 0, null}, {VpJar.method(layouts, "clear")}}) {
                ((java.lang.reflect.Method) change[0]).invoke(null, java.util.Arrays.copyOfRange(change, 1, change.length));
                assert !VpFloorPlans.unchanged(plan, 0, 0, 0) && VpFloorPlans.unchanged(plan, 0, 0, 0) : change[0];
            }
            for (String m : new String[] {"clear", "forget", "mapped", "put", "unmapped"}) assert VpJar.calls(l.own.get(VpFloorPlans.LAYOUTS), m, "pzbutter/VpFloorPlans", "bump") > 0 : m;
            assert VpJar.calls(l.own.get(VpFloorPlans.PLANS), "snapshot", "pzbutter/VpFloorPlans", "unchanged") == 1;
            assert VpJar.calls(l.own.get(VpFloorPlans.PLANS), "snapshot", "viewpoint/light/ApertureBuilder", "refresh") == 1;
        }
    }
}

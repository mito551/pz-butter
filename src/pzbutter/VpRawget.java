package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * C-265 (Viewpoint F4): Viewpoint's advice on {@code KahluaTableImpl.rawget} calls {@code FixHooks.skipTableGet(key)} on entry and
 * {@code FixHooks.tableGet(table, key, result)} on exit. For an Integer key (every Lua array read) both answer "not ours" through
 * {@code TableReads.ours}, after a counter bump and three static reads. These two patches answer that directly: {@code skipTableGet}
 * returns false and {@code tableGet} returns the result it was given, for an Integer key only; every other key runs Viewpoint's own code.
 * Held (off): {@code overrides=+vp.rawgetFast}. The saving is an estimated 3-5 ns per array read, so the A/B decides (R-273 counts).
 */
@Uses({"modViewpoint"})
@On(Threads.Kind.ANY)
public final class VpRawget {
    private VpRawget() {}

    public static final AddonGate GATE = AddonGate.held(Addons.VP, "rawgetFast");

    @Patch(className = "viewpoint.FixHooks", methodName = "skipTableGet")
    public static class Skip {
        /** True = skip Viewpoint's body: the default answer of a skipped boolean method is false, which is what it gives for an Integer key. */
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object key) {
            return GATE.on && key instanceof Integer;
        }
    }

    @Patch(className = "viewpoint.FixHooks", methodName = "tableGet")
    public static class Get {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) Object key) {
            return GATE.on && key instanceof Integer;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(1) Object key, @Patch.Argument(2) Object result, @Patch.Return(readOnly = false) Object ret) {
            if (GATE.on && key instanceof Integer) ret = result;
        }
    }
}

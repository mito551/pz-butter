package pr.perf;

import me.zed_0xff.zombie_buddy.Patch;

/** Both targets are the Project Reflections V2 settings getters: only their answers change, none of its drawing code. */
public final class Patches {
    private Patches() {}

    @Patch(className = "prv2.Settings", methodName = "refreshEvery")
    public static class RefreshEvery {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = Rates.refresh(ret); }
    }

    @Patch(className = "prv2.Settings", methodName = "backEvery")
    public static class BackEvery {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = Rates.back(ret); }
    }
}

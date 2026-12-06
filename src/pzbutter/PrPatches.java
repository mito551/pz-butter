package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Both targets are the Project Reflections V2 settings getters: only their answers change, none of its drawing code. */
@On(Threads.Kind.ANY)
public final class PrPatches {
    private PrPatches() {}

    @Patch(className = "prv2.Settings", methodName = "refreshEvery")
    @Uses({"modProjectReflectionsRefresh"})
    public static class RefreshEvery {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = PrRates.refresh(ret); }
    }

    @Patch(className = "prv2.Settings", methodName = "backEvery")
    @Uses({"modProjectReflectionsBack"})
    public static class BackEvery {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = PrRates.back(ret); }
    }
}

package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

// TODO: Variant rounds (V-013)
/**
 * KP-1: the tsarslib throttle's hook. ModData.request(String) only forwards to
 * GlobalModData.instance.request(key), so a skipped call returns nothing, as Lua expects.
 */
@Uses({"mod:PZButter_Mods.tsarslib"})
@On(Threads.Kind.ANY)
public final class TsarPatches {
    private TsarPatches() {}

    @Patch(className = "zombie.world.moddata.ModData", methodName = "request")
    public static class ModDataRequest {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String key) { return TsarThrottle.onRequest(key); }
    }
}

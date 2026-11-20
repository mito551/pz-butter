package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Plan 30: boot-wait hooks. Task 2 only places bootSampler's marks; Task 4 adds the bootDirCache holders. */
@On(Threads.Kind.ANY)
public final class BootDirPatches {
    private BootDirPatches() {}

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMods")
    @Uses({"bootSampler"})
    public static class LoadModsMark {
        @Patch.OnEnter
        public static void enter() { BootSampler.mark("game.loadMods"); }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "LoadDirBase")
    @Uses({"bootSampler"})
    public static class LuaLoadMark {
        @Patch.OnEnter
        public static void enter() { BootSampler.mark("lua.loadDirBase"); }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"bootSampler"})
    public static class WorldEnterMark {
        @Patch.OnEnter
        public static void enter() { BootSampler.mark("world.enter"); }
    }
}

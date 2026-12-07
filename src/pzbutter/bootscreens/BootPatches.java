package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Hooks of the boot loading screen (BootScreen). Pseudo key only: the screen has no switch, ModCompat switches it off when
 * another mod patches these methods. Boot runs before the frame loop, so these are not main-thread gated; BootScreen
 * draws only from the thread that reported the first stage. Every advice is a pass-through that never throws.
 */
@Uses({BootScreen.COMPAT})
@On(Threads.Kind.ANY)
public final class BootPatches {
    private BootPatches() {}

    /** The game's stage text: "Loading Mods", the Lua, scripts and clothing lines, models and animations, and so on. */
    @Patch(className = "zombie.GameWindow", methodName = "DoLoadingText")
    public static class Stage {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String text) { BootScreen.stage(text); }
    }

    @Patch(className = "zombie.GameWindow", methodName = "doEpilepsyWarningText")
    public static class Warning {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { BootScreen.warned(); }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMod")
    @Uses({BootScreen.COMPAT, "bootScreens"})
    public static class Mod {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String id) { BootScreen.file(id); }

        /** The progress bar's mod tick (was LoadPatches.ProgressMod: one holder for the unit). */
        @Patch.OnExit
        public static void exit() { BootProgress.tick(BootProgress.MOD); }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "RunLua")
    public static class Lua {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String path) { BootScreen.file(path); }
    }

    @Patch(className = "zombie.scripting.ScriptManager", methodName = "LoadFile")
    public static class Script {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(1) String path) { BootScreen.file(path); }
    }

    /** One call per script block: thousands of calls, so the fast path is one volatile read and one nanoTime. */
    @Patch(className = "zombie.scripting.ScriptManager", methodName = "CreateFromToken")
    public static class Token {
        @Patch.OnEnter
        public static void enter() { BootScreen.pulse(); }
    }

    /** The main thread's wait for texture and model loads. */
    @Patch(className = "zombie.fileSystem.FileSystemImpl", methodName = "updateAsyncTransactions")
    public static class Assets {
        @Patch.OnEnter
        public static void enter() { BootScreen.pulse(); }
    }

    /** Boot is over: the screen retires and saves this boot's stage offsets. */
    @Patch(className = "zombie.gameStates.MainScreenState", methodName = "enter")
    public static class Menu {
        @Patch.OnEnter
        public static void enter() { BootScreen.retire(); }
    }
}

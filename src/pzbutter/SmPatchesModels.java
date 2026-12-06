package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** U1, on Size Matters' own class. Every advice body swallows failures: it never reaches Size Matters' code. */
@Uses({"modSizeMatter"})
@On(Threads.Kind.ANY)
public final class SmPatchesModels {
    private SmPatchesModels() {}

    @Patch(className = "igorgogolev.zombieheight.PlayerModels", methodName = "selectVisual")
    public static class SelectVisual {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("pzbSkip") boolean skip) {
            skip = SmModelGate.skip();
            return skip;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(1) Object in, @Patch.Return(readOnly = false) Object out, @Patch.Local("pzbSkip") boolean skip) {
            if (skip) out = in;
        }
    }

    /** selectCharacter reads the character's visual by reflection before it calls selectVisual. */
    @Patch(className = "igorgogolev.zombieheight.PlayerModels", methodName = "selectCharacter")
    public static class SelectCharacter {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("pzbSkip") boolean skip) {
            skip = SmModelGate.skip();
            return skip;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(1) Object in, @Patch.Return(readOnly = false) Object out, @Patch.Local("pzbSkip") boolean skip) {
            if (skip) out = in;
        }
    }

    @Patch(className = "igorgogolev.zombieheight.PlayerModels", methodName = "bindAtlasVisual")
    public static class BindAtlasVisual {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { SmModelGate.boundQuiet(); }
    }
}

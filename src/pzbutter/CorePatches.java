package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Menu/options-screen Core hooks: one holder per game method; each advice calls one shim here. */
@On(Threads.Kind.ANY)
public final class CorePatches {
    private CorePatches() {}

    /** queryCache: the first texture-compression answer is kept; later calls return it without a render trip. */
    @Patch(className = "zombie.core.Core", methodName = "allowOptionTextureCompression")
    @Uses({"queryCache"})
    public static class TextureCompression {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return QueryCache.texCompressionSkip(); }
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean allowed) {
            allowed = QueryCache.texCompressionAnswer(allowed);
        }
    }

    /** queryCache: a display mode equal to the live one needs no render round-trip (the engine's own early-out test). */
    @Patch(className = "zombie.core.Core", methodName = "setDisplayMode")
    @Uses({"queryCache"})
    public static class DisplayMode {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int width,
                                    @Patch.Argument(1) int height,
                                    @Patch.Argument(2) boolean fullscreen) {
            return QueryCache.displayModeSame(width, height, fullscreen);
        }
    }
}

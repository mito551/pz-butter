package pzbutter;

/**
 * queryCache: a capability query answered once instead of one blocking render-thread trip per call
 * (the options screen asks several times per open; the lambda reads only immutable session state).
 * The first call runs the stock body and keeps its answer; every later call is skipped and answered
 * from the kept one. Unchanged display-mode requests are skipped the same way (the engine compares
 * the same four-way test only after the caller has paid for the trip).
 */
public final class QueryCache {
    public static final Guard guard = new Guard("queryCache");

    /** -1 not yet known, 0 false, 1 true. */
    static volatile int texCompression = -1;
    static long served, displayModeSkipped;

    public static void init() { guard.arm(); }

    /** True once the stock answer is kept (skipOn for allowOptionTextureCompression). */
    @Guarded("QueryCache.guard")
    public static boolean texCompressionSkip() { return texCompression >= 0; }

    @Guarded("QueryCache.guard")
    public static boolean texCompressionAnswer(boolean allowed) {
        if (texCompression >= 0) { served++; return texCompression == 1; }
        texCompression = allowed ? 1 : 0;
        return allowed;
    }

    /** True when the requested display mode already matches the live one (skipOn for setDisplayMode). */
    @Guarded(value = "QueryCache.guard", orElse = "false", check = true)
    public static boolean displayModeSame(int width, int height, boolean fullscreen) {
        try {
            return org.lwjglx.opengl.Display.getWidth() == width
                && org.lwjglx.opengl.Display.getHeight() == height
                && org.lwjglx.opengl.Display.isFullscreen() == fullscreen
                && org.lwjglx.opengl.Display.isBorderlessWindow()
                   == zombie.core.Core.getInstance().getOptionBorderlessWindow();
        } catch (Throwable t) { return false; }   // anything unexpected: let the engine do it
    }

    static void resetForTest() {
        texCompression = -1; served = 0; displayModeSkipped = 0; guard.rearm();
    }
}

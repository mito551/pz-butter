package pzbutter;

/**
 * Plan 32 textureCap. The game's max texture size option (256, 512, 1024 or 2048) is applied by TextureID.limitMaxSize only to textures whose
 * pack flags carry bit 128 (or 256 for vehicles); tile packs carry neither, so no option value shrinks them. With textureCap = N px, a pack's
 * flags get bit 128 (the game's own downscale then applies to its pages) and Core.getMaxTextureSize answers at most N. Cheaper load and less video
 * memory for a visible loss of texture detail; off (0) by default.
 */
public final class TextureCap {
    private TextureCap() {}

    static final Guard guard = new Guard("textureCap");
    /** FileSystemImpl pack flag: the max texture size option applies. */
    static final int MAX_SIZE_FLAG = 128;
    static volatile int cap;
    static long packsFlagged;

    static void init() {
        try {
            cap = Settings.num("textureCap", 0, 0, 8192);
            guard.on = Settings.enabled && cap > 0;
        } catch (Throwable t) { guard.on = false; cap = 0; }
    }

    /** The flags of a texture pack with the size-limit bit added. */
    static int withFlag(int flags) { return flags | MAX_SIZE_FLAG; }

    /** The answer of Core.getMaxTextureSize under a cap: the smaller of the two (a non-positive answer takes the cap). */
    static int limit(int cap, int answer) { return cap > 0 && (answer <= 0 || cap < answer) ? cap : answer; }

    /** FileSystemImpl.getTexturePackFlags exit. */
    public static int flags(int flags) {
        try {
            if (!guard.on) return flags;
            packsFlagged++;
            return withFlag(flags);
        } catch (Throwable t) { guard.fail(t); return flags; }
    }

    /** Core.getMaxTextureSize exit. */
    public static int max(int answer) {
        try { return guard.on ? limit(cap, answer) : answer; }
        catch (Throwable t) { guard.fail(t); return answer; }
    }
}

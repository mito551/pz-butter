package pzbutter;

/**
 * Plan 32 textureCap. The game's max texture size option offers 256, 512, 1024 or 2048 and TextureID.limitMaxSize applies it to the textures whose
 * pack flags carry the size-limit bit (items, clothing, vehicles). With textureCap = N px, Core.getMaxTextureSize answers at most N, so those textures
 * can go below the option's lowest value. Tile packs are NOT touched: they carry no such bit, and setting it would make their sprites map to the wrong
 * part of the shrunken page (Plan 32 review, finding 1). Cheaper load and less video memory for less texture detail; off (0) by default.
 */
public final class TextureCap {
    private TextureCap() {}

    static final Guard guard = new Guard("textureCap");
    static volatile int cap;

    static void init() {
        try {
            cap = Settings.num("textureCap", 0, 0, 8192);
            guard.on = Settings.enabled && cap > 0;
        } catch (Throwable t) { guard.on = false; cap = 0; }
    }

    /** The answer of Core.getMaxTextureSize under a cap: the smaller of the two (a non-positive answer takes the cap). */
    static int limit(int cap, int answer) { return cap > 0 && (answer <= 0 || cap < answer) ? cap : answer; }

    /** Core.getMaxTextureSize exit. */
    public static int max(int answer) {
        try { return guard.on ? limit(cap, answer) : answer; }
        catch (Throwable t) { guard.fail(t); return answer; }
    }
}

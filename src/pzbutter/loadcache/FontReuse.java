package pzbutter;

import java.util.Map;

/**
 * fontReuse (audit B-09): GameWindow.init runs initFonts twice, the second time after the mods are loaded, and each run destroys
 * and loads every font file (about 50 .fnt and .png). What TextManager.Init loads depends on the language, the dyslexic-font and
 * font-size options and on which "media/fonts/" files exist where (a mod may add or replace one); the second run is skipped when
 * all of that is the same as at the end of the last run that finished.
 */
@On(Threads.Kind.ANY)
public final class FontReuse {
    private FontReuse() {}

    public static final Guard guard = new Guard("fontReuse");
    private static long last = Long.MIN_VALUE;
    private static boolean have;
    static int skipped, loaded;
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("fontReuse");

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExitCleanup.register(() -> have = false); }

    /** Order-independent signature of the font files: counts and hashes every active "media/fonts/" entry with where it comes from. */
    static long fileSig(Map<String, String> active) {
        long sum = 0;
        int n = 0;
        for (Map.Entry<String, String> e : active.entrySet()) {
            String k = e.getKey();
            if (!k.startsWith("media/fonts/")) continue;
            n++;
            sum += (long) k.hashCode() * 31 + e.getValue().hashCode();
        }
        return sum * 31 + n;
    }

    static long signature(String lang, boolean dyslexic, int size, Map<String, String> active) {
        return fileSig(active) * 31 + lang.hashCode() * 7L + (dyslexic ? 1 : 0) + size * 1000003L;
    }

    @SuppressWarnings("unchecked")
    private static long now() {
        var core = zombie.core.Core.getInstance();
        var active = (Map<String, String>) Game.peek(zombie.ZomboidFileSystem.class, "activeFileMap", zombie.ZomboidFileSystem.instance);
        return signature(zombie.core.Translator.getLanguage().name(), core.getOptionEnableDyslexicFont(), core.getOptionFontSizeReal(), active);
    }

    /** TextManager.Init entry: true when the fonts already loaded are the ones this run would load. Never throws. */
    public static boolean unchanged() {
        if (!guard.on || !have) return false;
        try {
            if (now() != last) return false;
            skipped++; WORK.increment();
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** TextManager.Init exit of a run that loaded fonts: remembers what they were made from (a run that threw forgets). */
    public static void loadedNow(boolean failed) {
        if (failed) { have = false; return; }
        if (!guard.on) return;
        try { last = now(); have = true; loaded++; } catch (Throwable t) { guard.fail(t); have = false; }
    }
}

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

    public static final Guard guard = Guard.auto("fontReuse");
    private static Object last;
    private static boolean have;
    static int skipped, loaded;
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("fontReuse");

    private static final class H {
        static final java.lang.invoke.VarHandle ACTIVE = Game.field(zombie.ZomboidFileSystem.class, "activeFileMap", Map.class);
    }

    /** What a font load depends on, compared with equals (no hash can collide): the language, the two options and every active "media/fonts/" entry with where it comes from. */
    static Object signature(String lang, boolean dyslexic, int size, Map<String, String> active) {
        Map<String, String> fonts = new java.util.HashMap<>();
        for (Map.Entry<String, String> e : active.entrySet()) if (e.getKey().startsWith("media/fonts/")) fonts.put(e.getKey(), e.getValue());
        return java.util.Arrays.asList(lang, dyslexic, size, fonts);
    }

    @SuppressWarnings("unchecked")
    private static Object now() {
        var core = zombie.core.Core.getInstance();
        var active = (Map<String, String>) (H.ACTIVE != null ? H.ACTIVE.get(zombie.ZomboidFileSystem.instance)
            : Game.peek(zombie.ZomboidFileSystem.class, "activeFileMap", zombie.ZomboidFileSystem.instance));
        return signature(zombie.core.Translator.getLanguage().name(), core.getOptionEnableDyslexicFont(), core.getOptionFontSizeReal(), active);
    }

    /** TextManager.Init entry: true when the fonts already loaded are the ones this run would load. Never throws. */
    public static boolean unchanged() {
        if (!guard.on || !have) return false;
        try {
            if (!now().equals(last)) return false;
            skipped++; WORK.increment();
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /**
     * TextManager.Init exit of a run that loaded fonts: remembers what they were made from (a run that threw forgets).
     * Records even before Guard.armAll() runs during loadMods() (C-552), so initFonts() #1 is captured and #2 can skip!
     */
    public static void loadedNow(boolean failed) {
        if (failed) { have = false; return; }
        if (!guard.on && !Settings.flag("fontReuse")) return;
        try { last = now(); have = true; loaded++; } catch (Throwable t) { guard.fail(t); have = false; }
    }
}

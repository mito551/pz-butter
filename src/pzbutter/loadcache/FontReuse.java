package pzbutter;

import java.util.Map;

/**
 * fontReuse (audit B-09): initFonts destroys and loads every font file (about 50 .fnt and .png). What TextManager.Init loads depends on
 * the language, the dyslexic-font and font-size options and on which "media/fonts/" files exist where (a mod may add or replace one); a
 * run is skipped when all of that is the same as at the end of the last run that finished.
 *
 * <p>This saves nothing at a normal start (C-552). The game runs initFonts twice there, but the first run is over before any Java mod is
 * patched in, so the second is the first one seen. It must not be skipped either: in the first run three fonts fail to load their
 * picture, and only the second gets them. A later run (Core.ResetLua after a changed mod list) can be skipped.
 */
@On(Threads.Kind.ANY)
public final class FontReuse {
    private FontReuse() {}

    public static final Guard guard = Guard.auto("fontReuse");
    private static Object last;
    private static boolean have;
    static int skipped, loaded;
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("fontReuse");

    static { WorldExit.join("fontReuse", () -> have = false); }

    /** What a font load depends on, compared with equals (no hash can collide): the language, the two options and every active "media/fonts/" entry with where it comes from. */
    static Object signature(String lang, boolean dyslexic, int size, Map<String, String> active) {
        Map<String, String> fonts = new java.util.HashMap<>();
        for (Map.Entry<String, String> e : active.entrySet()) if (e.getKey().startsWith("media/fonts/")) fonts.put(e.getKey(), e.getValue());
        return java.util.Arrays.asList(lang, dyslexic, size, fonts);
    }

    /** Which parts of two signatures differ, for the log; of the font files the first three names. */
    static String differs(Object was, Object is) {
        var a = (java.util.List<?>) was;
        var b = (java.util.List<?>) is;
        var out = new java.util.StringJoiner(", ");
        String[] plain = {"language", "dyslexic font", "font size"};
        for (int i = 0; i < plain.length; i++) if (!a.get(i).equals(b.get(i))) out.add(plain[i] + " " + a.get(i) + " -> " + b.get(i));
        Map<?, ?> x = (Map<?, ?>) a.get(3), y = (Map<?, ?>) b.get(3);
        if (!x.equals(y)) {
            var names = new java.util.TreeSet<String>();
            for (Object k : x.keySet()) if (!java.util.Objects.equals(x.get(k), y.get(k))) names.add((String) k);
            for (Object k : y.keySet()) if (!x.containsKey(k)) names.add((String) k);
            out.add("font files " + names.stream().limit(3).toList());
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static Object now() {
        var core = zombie.core.Core.getInstance();
        var active = (Map<String, String>) Game.peek(zombie.ZomboidFileSystem.class, "activeFileMap", zombie.ZomboidFileSystem.instance);
        return signature(zombie.core.Translator.getLanguage().name(), core.getOptionEnableDyslexicFont(), core.getOptionFontSizeReal(), active);
    }

    /** The height the game believed in while {@link #windowSize} has lent it the real one; 0: nothing lent. */
    private static int heightBefore;

    /**
     * TextManager.Init entry, before the font size is chosen: on Linux the window gets its real size a moment after it was made, and the game asks for it
     * again only in the main menu, so the first fonts were those of a 480 lines high window (C-565). The real height counts for this load only: the game's
     * own setScreenSize fires a Lua event, and before Lua exists that leaves the event broken and the main menu dead. Never throws.
     */
    public static void windowSize() {
        try {
            if (zombie.network.GameServer.server || zombie.core.Core.isUseGameViewport()) return;
            lendHeight(zombie.core.opengl.RenderThread.getDisplayHeight());
        } catch (Throwable t) { Log.say("ui: window size not asked for: " + t); }
    }

    static void lendHeight(int real) {
        if (real <= 0 || real == zombie.core.Core.height) return;
        Log.say("ui: the window is " + real + " high by now, not " + zombie.core.Core.height + ": fonts for that size");
        heightBefore = zombie.core.Core.height;
        zombie.core.Core.height = real;
    }

    /** TextManager.Init exit, after the load is remembered: the game's own size again, it notices the change itself later. */
    public static void heightBack() {
        if (heightBefore == 0) return;
        zombie.core.Core.height = heightBefore;
        heightBefore = 0;
    }

    /** TextManager.Init entry: true when the fonts already loaded are the ones this run would load. Never throws. */
    public static boolean unchanged() {
        if (!guard.on || !have) return false;
        try {
            Object is = now();
            if (!is.equals(last)) { Log.say("fontReuse: fonts loaded again, changed: " + differs(last, is)); return false; }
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

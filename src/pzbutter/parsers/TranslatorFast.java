package pzbutter;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * translatorFast (audit B-06), two exact shortcuts in Translator.loadFiles: (1) formatFixer runs a regex over every translation
 * string (tens of thousands) although its pattern needs a '%', so a string without one comes back as it is; (2) tryFillMapFromFile
 * asks the disk whether "root/media/lua/shared/Translate/LANG/NAME.json" exists for every mod, category and language (thousands
 * of stat calls), so a root without the Translate/LANG folder is answered from a per-load memory of that folder.
 */
@On(Threads.Kind.ANY)
public final class TranslatorFast {
    private TranslatorFast() {}

    public static final Guard guard = new Guard("translatorFast");
    private static final ConcurrentHashMap<String, Boolean> dirs = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();   // several threads read translations

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExitCleanup.register(dirs::clear); }

    /** A new load starts: forget which folders exist. */
    @Guarded("guard")
    public static void reset() { dirs.clear(); }

    /** formatFixer entry: the string itself when the format pattern would not change it, else null (stock runs). */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static String fixed(String s) { if (!unchanged(s)) return null; WORK.increment(); return s; }
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("translatorFast");

    /** True when the string has nothing for the format pattern to change. */
    public static boolean unchanged(String s) { return s != null && s.indexOf('%') < 0; }

    /** True when root has no Translate folder for the language: its file cannot exist. */
    public static boolean noFolder(String root, Object language) {
        if (root == null) return false;
        String key = root + "|" + language;
        Boolean has = dirs.get(key);
        if (has == null) { has = new File(root + "/media/lua/shared/Translate/" + language).isDirectory(); dirs.put(key, has); probes.incrementAndGet(); }
        if (!has) WORK.increment();
        return !has;
    }

    @Patch(className = "zombie.core.Translator", methodName = "formatFixer", strictMatch = true)
    @Uses({"translatorFast"})
    public static class Fixer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String input, @Patch.Local("r") String r) {
            r = fixed(input);
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("r") String r) { if (r != null) ret = r; }
    }

    @Patch(className = "zombie.core.Translator", methodName = "tryFillMapFromFile", strictMatch = true)
    @Uses({"translatorFast"})
    public static class Fill {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String rootDir, @Patch.Argument(3) Object language) {
            if (!guard.on) return false;
            try { return noFolder(rootDir, language); } catch (Throwable t) { guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.Translator", methodName = "loadFiles", strictMatch = true)
    @Uses({"translatorFast"})
    public static class Load {
        @Patch.OnEnter
        public static void enter() { reset(); }
    }
}

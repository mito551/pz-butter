package pzbutter;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import zombie.core.Core;
import zombie.core.Translator;
import java.util.concurrent.ConcurrentHashMap;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * translatorFast (audit B-06), four exact shortcuts in Translator.loadFiles: (1) formatFixer runs a regex over every translation
 * string (tens of thousands) although its pattern needs a '%', so a string without one comes back as it is; (2) tryFillMapFromFile
 * asks the disk whether "root/media/lua/shared/Translate/LANG/NAME.json" exists for every mod, category and language (thousands
 * of stat calls), so a root without the Translate/LANG folder is answered from a per-load memory of that folder. (3) a flat
 * {"key": "value"} file is read in one pass instead of through JSONObject's reader; anything else in it goes to stock.
 * (4) with the game in the default language, the second read of every Recorded_Media file (the EN fallback map) is a copy
 * of the map already loaded.
 */
@On(Threads.Kind.ANY)
public final class TranslatorFast {
    private TranslatorFast() {}

    public static final Guard guard = new Guard("translatorFast");
    private static final ConcurrentHashMap<String, Boolean> dirs = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();   // several threads read translations

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExit.join("translatorFast", dirs::clear).holds(dirs::size); }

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

    /**
     * The file's object as stock's toMap builds it (same map classes, same insertion order, so the same iteration order), or
     * null for anything but one object of distinct string keys and string values written in plain JSON.
     */
    public static Map<String, String> parseFlat(String s) {
        Map<String, String> read = new HashMap<>();
        int[] at = {0};
        if (!next(s, at, '{')) return null;
        if (!next(s, at, '}')) {
            do {
                String k = string(s, at);
                if (k == null || !next(s, at, ':')) return null;
                String v = string(s, at);
                if (v == null || read.put(k, v) != null) return null;
            } while (next(s, at, ','));
            if (!next(s, at, '}')) return null;
        }
        if (skip(s, at[0]) != s.length()) return null;
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, String> e : read.entrySet()) out.put(e.getKey(), e.getValue());
        return out;
    }

    private static int skip(String s, int i) {
        while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++;
        return i;
    }

    private static boolean next(String s, int[] at, char c) {
        int i = skip(s, at[0]);
        if (i >= s.length() || s.charAt(i) != c) return false;
        at[0] = i + 1;
        return true;
    }

    private static String string(String s, int[] at) {
        if (!next(s, at, '"')) return null;
        StringBuilder b = null;
        int from = at[0];
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                at[0] = i + 1;
                return b == null ? s.substring(from, i) : b.append(s, from, i).toString();
            }
            if (c < ' ' && c != '\t') return null;
            if (c != '\\') continue;
            if (b == null) b = new StringBuilder();
            b.append(s, from, i);
            if (++i >= s.length()) return null;
            char e = s.charAt(i);
            if (e == 'u') {
                if (i + 4 >= s.length()) return null;
                int code = 0;
                for (int n = 1; n <= 4; n++) {
                    int d = Character.digit(s.charAt(i + n), 16);
                    if (d < 0 || s.charAt(i + n) > 'f') return null;
                    code = code * 16 + d;
                }
                b.append((char) code);
                i += 4;
            } else {
                int k = "btnfr\"\\/".indexOf(e);
                if (k < 0) return null;
                b.append("\b\t\n\f\r\"\\/".charAt(k));
            }
            from = i + 1;
        }
        return null;
    }

    /** Stock's rule for one file's entries: an empty value never replaces one already there. */
    public static void merge(Map<String, String> from, Map<String, String> into, Function<String, String> fixer) {
        from.forEach((k, v) -> { if (!into.containsKey(k) || !v.isEmpty()) into.put(k, fixer.apply(v)); });
    }

    /** True when the file was handled (merged, or absent); false leaves it to stock. */
    public static boolean fill(String root, String name, Map<String, String> map, Object language, Function<String, String> fixer) throws IOException {
        if (Core.IS_DEV) return false;   // stock validates the base files and prints what it finds
        File file = new File(root + "/media/lua/shared/Translate/" + language + "/" + name + ".json");
        if (!file.exists()) return true;
        String content;
        try { content = Files.readString(file.toPath()); } catch (IOException e) { return false; }   // stock reports it
        Map<String, String> read = parseFlat(content);
        if (read == null) return false;
        merge(read, map, fixer);
        WORK.increment();
        return true;
    }

    private static volatile Map<String, String> media, mediaEn;

    /** True when the call would re-read, for the EN fallback map, what the language's own map already holds. */
    @SuppressWarnings("unchecked")
    public static boolean copyMedia(Map<String, String> target, Object language) throws ReflectiveOperationException {
        if (mediaEn == null) {
            Field m = Translator.class.getDeclaredField("recordedMedia"), en = Translator.class.getDeclaredField("recordedMedia_EN");
            m.setAccessible(true);
            en.setAccessible(true);
            media = (Map<String, String>) m.get(null);
            mediaEn = (Map<String, String>) en.get(null);
        }
        if (target != mediaEn || language != Translator.getDefaultLanguage() || Translator.getLanguage() != language) return false;
        merge(media, mediaEn, Function.identity());   // already through formatFixer
        WORK.increment();
        return true;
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
        public static boolean enter(@Patch.Argument(0) String rootDir, @Patch.Argument(1) String fileName,
                @Patch.Argument(2) Map<String, String> map, @Patch.Argument(3) Object language, @Patch.Argument(4) Function<String, String> fixer) {
            if (!guard.on) return false;
            try {
                return copyMedia(map, language) || noFolder(rootDir, language) || fill(rootDir, fileName, map, language, fixer);
            } catch (Throwable t) { guard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.core.Translator", methodName = "loadFiles", strictMatch = true)
    @Uses({"translatorFast"})
    public static class Load {
        @Patch.OnEnter
        public static void enter() { reset(); }
    }
}

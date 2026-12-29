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

    public static final Guard guard = Guard.auto("translatorFast");
    private static final java.util.Set<String> MISSING = java.util.Set.of();
    private static final ConcurrentHashMap<String, java.util.Set<String>> dirs = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();   // several threads read translations
    private static volatile boolean mediaCopied;

    static { WorldExit.join("translatorFast", TranslatorFast::resetState).holds(dirs::size); }

    private static void resetState() { dirs.clear(); mediaCopied = false; }

    /** A new load starts: forget which folders exist and allow one Recorded_Media_EN copy. */
    @Guarded("guard")
    public static void reset() { resetState(); }

    /** formatFixer entry: the string itself when the format pattern would not change it, else null (stock runs). */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static String fixed(String s) { if (!unchanged(s)) return null; WORK.increment(); return s; }
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("translatorFast");

    /** True when the string has nothing for the format pattern to change. */
    public static boolean unchanged(String s) { return s != null && s.indexOf('%') < 0; }

    /** The .json names of a folder in lower case (Windows and Proton find a file whatever its case), listed once per (root, language): 1 readdir instead of ~30 stat() calls. */
    private static java.util.Set<String> dirFiles(String root, Object language) {
        String key = root + "|" + language;
        java.util.Set<String> set = dirs.get(key);
        if (set != null) return set;
        File dir = new File(root + "/media/lua/shared/Translate/" + language);
        probes.incrementAndGet();
        String[] list = dir.list();
        if (list == null) {
            dirs.put(key, MISSING);
            return MISSING;
        }
        java.util.HashSet<String> found = new java.util.HashSet<>(Math.max(16, list.length * 2));
        for (String fn : list) {
            String low = fn.toLowerCase(java.util.Locale.ROOT);
            if (low.endsWith(".json")) found.add(low);
        }
        dirs.put(key, found);
        return found;
    }

    /** True when root has no Translate folder for the language: its file cannot exist. */
    public static boolean noFolder(String root, Object language) {
        if (root == null) return false;
        boolean absent = dirFiles(root, language) == MISSING;
        if (absent) WORK.increment();
        return absent;
    }

    /** Reusable scratch state for flat JSON parsing (no int[] alloc, reusable StringBuilder). */
    private static final class Scratch {
        final StringBuilder sb = new StringBuilder(128);
        int pos;
    }
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /**
     * The file's object as stock's toMap builds it (same map classes, same insertion order, so the same iteration order), or
     * null for anything but one object of distinct string keys and string values written in plain JSON.
     */
    public static Map<String, String> parseFlat(String s) {
        Map<String, String> read = parseIntoFresh(s);
        if (read == null) return null;
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, String> e : read.entrySet()) out.put(e.getKey(), e.getValue());
        return out;
    }

    /** Parses a flat JSON object directly into a single HashMap (no duplicate-check side table, no second-map copy). */
    private static Map<String, String> parseIntoFresh(String s) {
        Scratch sc = SCRATCH.get();
        int len = s.length();
        sc.pos = 0;
        if (!next(s, len, sc, '{')) return null;
        Map<String, String> read = new HashMap<>();
        if (!next(s, len, sc, '}')) {
            do {
                String k = string(s, len, sc);
                if (k == null || !next(s, len, sc, ':')) return null;
                String v = string(s, len, sc);
                if (v == null || read.put(k, v) != null) return null;
            } while (next(s, len, sc, ','));
            if (!next(s, len, sc, '}')) return null;
        }
        if (skip(s, len, sc.pos) != len) return null;
        return read;
    }

    /**
     * Fast path for fill() when the target map is empty (base game files, >85% of all entries): parses and fixes directly
     * into target in ONE HashMap pass (0 intermediate maps, 0 merge pass). On any syntax error or duplicate key, clears target
     * back to empty and returns false so stock handles it identically.
     */
    private static boolean parseDirectEmpty(String s, Map<String, String> into, Function<String, String> fixer) {
        Scratch sc = SCRATCH.get();
        int len = s.length();
        sc.pos = 0;
        if (!next(s, len, sc, '{')) return false;
        if (!next(s, len, sc, '}')) {
            do {
                String k = string(s, len, sc);
                if (k == null || !next(s, len, sc, ':')) { into.clear(); return false; }
                String v = string(s, len, sc);
                if (v == null) { into.clear(); return false; }
                String fixed = unchanged(v) ? v : fixer.apply(v);
                if (into.put(k, fixed) != null) { into.clear(); return false; }
            } while (next(s, len, sc, ','));
            if (!next(s, len, sc, '}')) { into.clear(); return false; }
        }
        if (skip(s, len, sc.pos) != len) { into.clear(); return false; }
        return true;
    }

    private static int skip(String s, int len, int i) {
        while (i < len) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') break;
            i++;
        }
        return i;
    }

    private static boolean next(String s, int len, Scratch sc, char c) {
        int i = skip(s, len, sc.pos);
        if (i >= len || s.charAt(i) != c) return false;
        sc.pos = i + 1;
        return true;
    }

    private static String string(String s, int len, Scratch sc) {
        if (!next(s, len, sc, '"')) return null;
        StringBuilder b = null;
        int from = sc.pos;
        for (int i = from; i < len; i++) {
            char c = s.charAt(i);
            if (c == '"') {
                sc.pos = i + 1;
                return b == null ? s.substring(from, i) : b.append(s, from, i).toString();
            }
            if (c < ' ' && c != '\t') return null;
            if (c != '\\') continue;
            if (b == null) { b = sc.sb; b.setLength(0); }
            b.append(s, from, i);
            if (++i >= len) return null;
            char e = s.charAt(i);
            switch (e) {
                case 'b' -> b.append('\b');
                case 't' -> b.append('\t');
                case 'n' -> b.append('\n');
                case 'f' -> b.append('\f');
                case 'r' -> b.append('\r');
                case '"' -> b.append('"');
                case '\\' -> b.append('\\');
                case '/' -> b.append('/');
                case 'u' -> {
                    if (i + 4 >= len) return null;
                    int code = 0;
                    for (int n = 1; n <= 4; n++) {
                        char hc = s.charAt(i + n);
                        int d = hexDigit(hc);
                        if (d < 0) return null;
                        code = (code << 4) | d;
                    }
                    b.append((char) code);
                    i += 4;
                }
                default -> { return null; }
            }
            from = i + 1;
        }
        return null;
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    /** Stock's rule for one file's entries: an empty value never replaces one already there. */
    public static void merge(Map<String, String> from, Map<String, String> into, Function<String, String> fixer) {
        from.forEach((k, v) -> { if (!into.containsKey(k) || !v.isEmpty()) into.put(k, fixer.apply(v)); });
    }

    /** True when the file was handled (merged, or absent); false leaves it to stock. */
    public static boolean fill(String root, String name, Map<String, String> map, Object language, Function<String, String> fixer) throws IOException {
        if (Core.IS_DEV) return false;   // stock validates the base files and prints what it finds
        String fileName = name + ".json";
        if (root != null) {
            java.util.Set<String> present = dirFiles(root, language);
            if (present == MISSING || !present.contains(fileName.toLowerCase(java.util.Locale.ROOT))) return true;
        }
        File file = new File(root + "/media/lua/shared/Translate/" + language + "/" + fileName);
        if (!file.exists()) return true;   // there in another case, and this file system tells them apart
        String content;
        try { content = Files.readString(file.toPath()); } catch (IOException e) { return false; }   // stock reports it
        if (map.isEmpty()) {
            if (!parseDirectEmpty(content, map, fixer)) return false;
        } else {
            Map<String, String> read = parseIntoFresh(content);
            if (read == null) return false;
            for (Map.Entry<String, String> e : read.entrySet()) {
                String k = e.getKey(), v = e.getValue();
                if (!v.isEmpty() || !map.containsKey(k)) map.put(k, unchanged(v) ? v : fixer.apply(v));
            }
        }
        WORK.increment();
        return true;
    }

    private static volatile Map<String, String> media, mediaEn;

    /** True when the call would re-read, for the EN fallback map, what the language's own map already holds. Runs copy once per loadFiles(). */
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
        if (!mediaCopied) {
            merge(media, mediaEn, Function.identity());   // already through formatFixer
            mediaCopied = true;
        }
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

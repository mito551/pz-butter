package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Zomboid/PZButter.properties. Read once at mod load; any failure leaves every feature off. */
public final class Settings {
    static final String VERSION = "1.0";

    static final String DEFAULTS = Keys.template();

    public static volatile boolean enabled;
    public static volatile boolean frameLog;
    private static volatile Properties props = new Properties();
    private static volatile java.util.Map<String, String> resolved = java.util.Map.of();   // Overrides.resolve(props), rebuilt with props
    private static volatile File file;   // the loaded file's path: the page's writes go back there (setFromUi)

    /** Keys modCompat=auto switched off (ModCompat.init, after load): they answer the stock value whatever the file says. Cleared by load. */
    private static final java.util.Set<String> forcedOff = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean forced(String key) { return forcedOff.contains(key); }

    /** ModCompat's write: these keys answer stock until the next load. */
    static void force(java.util.Collection<String> keys) { forcedOff.addAll(keys); }

    /** The keys the yield coordinators (ModCoords) may switch off at main, after premain (WovenJar's staleness check reads them before that). */
    public static java.util.Set<String> coordinatedKeys() {
        return ModCoords.coordinatedKeys();
    }

    /** Test seams. */
    static void unforce(String key) { forcedOff.remove(key); }
    static java.util.Set<String> forcedSnapshot() { return new java.util.HashSet<>(forcedOff); }

    private enum Gate { OFF, STOCK, LIVE }

    /**
     * Unified gating across flag/num/text/mode: master switch (unless allowWhenDisabled), DEV_OFF,
     * knownUnsafe, JVM side, revisionGated, and modCompat forcedOff (forces = false sets the last one aside).
     */
    private static Gate gate(String key, Keys.Key k, boolean forces) {
        if (track) READ.add(key);
        assert k != null || key.startsWith("mod:") : "undeclared settings key " + key;
        if (!enabled && (k == null || !k.allowWhenDisabled())) return Gate.OFF;
        if (DEV_OFF.contains(key) || liveOff.contains(key)) return Gate.OFF;
        if (k != null && k.knownUnsafe() && !DEV_ALLOW_UNSAFE.contains(key)) return Gate.OFF;
        if (!Side.allowed(key, k)) return Gate.OFF;
        if (k != null && k.revisionGated() && !revisionVerified()) return Gate.OFF;
        return forces && forcedOff.contains(key) ? Gate.STOCK : Gate.LIVE;
    }

    /** Switches whose stock value is true (they only add a PZ Butter deviation when false): forced off means true. */
    static final java.util.Set<String> STOCK_ON = keysWhere(Keys.Key::stockOn);

    private Settings() {}

    /** The boolean keys: their template default is exactly true or false. The options page offers only these. */
    static final java.util.Set<String> BOOLEAN_KEYS = keysWhere(k -> k.type() == Keys.Type.FLAG && k.doc() != null);
    static final java.util.Map<String, String> BOOLEAN_DEFAULTS;
    static {
        java.util.Map<String, String> dflt = new java.util.HashMap<>();
        for (String k : BOOLEAN_KEYS) dflt.put(k, Keys.BY_NAME.get(k).dflt());
        BOOLEAN_DEFAULTS = java.util.Collections.unmodifiableMap(dflt);
    }

    public static void load() { Dirs.takeAlong(Dirs.home(), Dirs.zomboid()); load(Dirs.settings()); }

    /** The settings file in use, or null. */
    static File file() { return file; }

    /**
     * Parses the file once per distinct content: loading the same bytes again (premain, then Main) keeps the parsed
     * values and the lookup memo. forcedOff is cleared either way.
     */
    public static void load(File f) {
        enabled = frameLog = false;
        file = f;
        forcedOff.clear();
        try {
            if (!f.exists()) { f.getParentFile().mkdirs(); try (FileWriter w = new FileWriter(f)) { w.write(DEFAULTS); } }
            byte[] bytes = Files.readAllBytes(f.toPath());
            if (f.equals(loadedFile) && Arrays.equals(bytes, loadedBytes)) {
                enabled = bool(resolved.get("enabled"), true);
                frameLog = bool(resolved.get("frameLog"), false);
                return;
            }
            loadedFile = null;
            clearMemo();
            props = new Properties();
            Properties p = new Properties();
            int bom = bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF ? 3 : 0;
            p.load(new java.io.ByteArrayInputStream(bytes, bom, bytes.length - bom));   // a UTF-8 mark (Notepad) is not a key
            props = p;
            fold(p);
            applyDefaultResets(p);
            upgrade(f, p);
            resolved = Overrides.resolve(p);
            enabled = bool(resolved.get("enabled"), true);
            frameLog = bool(resolved.get("frameLog"), false);
            loadedBytes = bytes;
            loadedFile = f;
        } catch (Throwable t) {
            enabled = frameLog = false;
            file = null;   // a failed load leaves nothing the page could write back to
            loadedFile = null;
            clearMemo();
            props = new Properties();
            resolved = java.util.Map.of();
            Log.say("settings failed, all features off: " + t);
        }
    }

    static void applyDefaultResets(Properties p) {
        int have = 0, top = 0;
        try { have = Integer.parseInt(p.getProperty("defaultsRev", "0").trim()); } catch (NumberFormatException e) { }
        java.util.Map<String, String> ov = Overrides.parse(p.getProperty("overrides"));
        boolean ovChanged = false;
        for (var e : Keys.DEFAULT_RESETS.entrySet()) {
            top = Math.max(top, e.getKey());
            if (e.getKey() > have) for (String k : e.getValue()) { p.remove(k); ovChanged |= ov.remove(k) != null; }
        }
        if (ovChanged) p.setProperty("overrides", Overrides.render(ov));
        p.setProperty("defaultsRev", Integer.toString(Math.max(top, have)));
    }

    /**
     * Plan 38 T6: a line for a registry id that is not a visible key moves into the overrides line, where it beats an
     * existing token; a value equal to the default drops the id from overrides instead (run.sh --props appends lines
     * after a written file). Other lines stay here; render drops the ones no key knows.
     */
    static void fold(Properties p) {
        java.util.Map<String, String> ov = Overrides.parse(p.getProperty("overrides"));
        boolean changed = false;
        for (String n : p.stringPropertyNames()) {
            Keys.Key k = Keys.BY_NAME.get(n);
            if (k != null && Keys.retired(k) && !Keys.visible(k)) { p.remove(n); changed = true; continue; }   // Plan 39: retired lines are not kept
            if (k == null || n.equals("overrides") || Keys.visible(k)) continue;
            String v = p.getProperty(n).trim();
            if (v.chars().anyMatch(Character::isWhitespace)) continue;   // an overrides token cannot hold a space: the line stays
            p.remove(n);
            if (v.equals(k.dflt())) ov.remove(n);
            else ov.put(n, v);
            changed = true;
        }
        // a visible key belongs on its own line: an overrides token for it moves there (its own line, if any, is newer and wins)
        for (String n : java.util.List.copyOf(ov.keySet())) {
            Keys.Key k = Keys.BY_NAME.get(n);
            if (k != null && Keys.retired(k) && !Keys.visible(k)) { ov.remove(n); changed = true; continue; }
            if (k == null || !Keys.visible(k)) continue;
            String v = ov.remove(n);
            if (!p.containsKey(n)) p.setProperty(n, v);
            changed = true;
        }
        if (changed || p.containsKey("overrides")) p.setProperty("overrides", Overrides.render(ov));
    }

    /**
     * Brings the file up to the current template (render): every visible key with its comment and the user's value (or the
     * default), the overrides line, then add-on lines and values with a space; other unknown lines are dropped. A one-time
     * .bak keeps the original. Nothing is written when the file is already current. A failure leaves the file and the
     * loaded values alone.
     */
    static void upgrade(File f, Properties p) {
        try {
            String text = render(p);
            String old = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            if (text.equals(old)) return;
            File bak = new File(f.getPath() + ".bak");
            if (!bak.exists()) Files.copy(f.toPath(), bak.toPath());
            java.nio.file.Path tmp = f.toPath().resolveSibling(f.getName() + ".tmp");   // a failed write never truncates the file
            Files.write(tmp, text.getBytes(StandardCharsets.ISO_8859_1));
            Files.move(tmp, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable t) {
            Log.say("settings file not upgraded: " + t);
        }
    }

    /** The template with p's values in place. */
    static String render(Properties p) {
        StringBuilder b = new StringBuilder();
        for (String line : DEFAULTS.split("\n")) {
            int eq = line.indexOf('=');
            if (line.startsWith("#") || eq < 0) { b.append(line).append('\n'); continue; }
            String key = line.substring(0, eq);
            String v = p.getProperty(key);
            b.append(v != null ? entry(key, v) : line).append('\n');
        }
        // kept as lines: add-on ids (a dot in the name, such as sm.<id>, read by the add-ons themselves) and settings whose value
        // has a space (an overrides token cannot hold one); any other line no key knows is dropped (Plan 38: no backwards compatibility)
        java.util.List<String> extra = new java.util.ArrayList<>();
        for (String k : p.stringPropertyNames()) {
            Keys.Key key = Keys.BY_NAME.get(k);
            if (k.contains(".") || key != null && !Keys.visible(key) && !k.equals("overrides")) extra.add(k);
        }
        if (!extra.isEmpty()) {
            java.util.Collections.sort(extra);
            b.append("#\n# Add-on settings and values with a space (kept as written):\n");
            for (String k : extra) b.append(entry(k, p.getProperty(k))).append('\n');
        }
        return b.toString();
    }

    /** key=value escaped the way Properties.store writes it. Plain keys and values need no escaping and skip the store call. */
    static String entry(String key, String value) {
        if (plain(key) && plainValue(value)) return key + "=" + value;
        return entrySlow(key, value);
    }

    /** A value may also hold '=', '+' and inner spaces unescaped (Properties.load reads them back as written): the overrides line stays readable. */
    private static boolean plainValue(String s) {
        if (s.startsWith(" ")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(plainChar(c) || c == '=' || c == '+' || c == ' ')) return false;
        }
        return true;
    }

    private static boolean plainChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == ',' || c == '-';
    }

    private static boolean plain(String s) {
        for (int i = 0; i < s.length(); i++) if (!plainChar(s.charAt(i))) return false;
        return true;
    }

    /** The general case: backslashes, line breaks, \\uXXXX past Latin-1, and the other characters Properties.store escapes. */
    static String entrySlow(String key, String value) {
        try {
            Properties one = new Properties();
            one.setProperty(key, value);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            one.store(out, null);
            String s = out.toString(StandardCharsets.ISO_8859_1);   // a date comment line, then the entry
            return s.substring(s.indexOf('\n') + 1, s.length() - System.lineSeparator().length());
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** Features that passed their in-game check and default to on (still only with the master switch): computed from Keys. */
    static final java.util.Set<String> ON_BY_DEFAULT = keysWhere(k -> k.type() == Keys.Type.FLAG && k.dflt().equals("true") && !k.name().equals("enabled"));

    private static java.util.Set<String> keysWhere(java.util.function.Predicate<Keys.Key> p) {
        java.util.Set<String> r = new java.util.HashSet<>();
        for (Keys.Key k : Keys.BY_NAME.values()) if (p.test(k)) r.add(k.name());
        return java.util.Collections.unmodifiableSet(r);
    }

    /**
     * Lookup memo: each key's parsed value, filled on first read after a load and cleared by every load that parses and
     * by setFromUi. The master switch, the side gate and forcedOff (ModCompat sets it after load) are checked on every call.
     */
    private static final java.util.Map<String, Object> memo = new java.util.concurrent.ConcurrentHashMap<>();
    /** C-293: one memo per getter. A shared slot let a flag() read of a text or mode key leave a Boolean that text()/mode() then cast to String. */
    private static final java.util.Map<String, Object> memoNum = new java.util.concurrent.ConcurrentHashMap<>(),
        memoText = new java.util.concurrent.ConcurrentHashMap<>(), memoMode = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Object ABSENT = new Object();
    private static volatile File loadedFile;
    private static volatile byte[] loadedBytes;

    private static volatile java.util.Map<String, String> overridesMemo;
    private static volatile String overridesMemoSrc;

    private static void clearMemo() { memo.clear(); memoNum.clear(); memoText.clear(); memoMode.clear(); overridesMemo = null; overridesMemoSrc = null; }

    private static java.util.Map<String, String> overridesMap() {
        String s = props.getProperty("overrides");
        java.util.Map<String, String> m = overridesMemo;
        if (m != null && java.util.Objects.equals(s, overridesMemoSrc)) return m;
        m = Overrides.parse(s);
        overridesMemoSrc = s;
        overridesMemo = m;
        return m;
    }

    /** Verified revisions: both censuses ship in the jar, one per game build. */
    static volatile java.util.Set<String> VERIFIED_REVISIONS =
        java.util.Set.of("4a0e9546ec", "3d39148846", "bda9fe80f6");   // 42.21, 42.22, 42.23 (the 42.23 censuses ship; in-game confirmation owed, C-320)

    private static boolean revisionVerified() {
        try { return VERIFIED_REVISIONS.contains(Preload.gameRevision()); }
        catch (Throwable t) { return false; }
    }

    /** Bisecting only (C-199): -Dpzbutter.devOff=key1,key2 switches single features off, parts and fixes included. */
    private static final java.util.Set<String> DEV_OFF =
        java.util.Set.of(System.getProperty("pzbutter.devOff", "").split(","));

    /** Measuring only (DevToggle): keys switched off for one segment of a scene; replaced whole, never edited in place. */
    private static volatile java.util.Set<String> liveOff = java.util.Set.of();

    /** DevToggle: the keys that read as off from now on (empty set = none); the memo is dropped so every read sees it. */
    static void liveOff(java.util.Set<String> keys) { liveOff = keys; clearMemo(); }

    /**
     * Keys whose value is set from outside the file; each answers this value, parts and params included (their file lines are dropped on load,
     * so props cannot). A closed gate still wins. Dev runs fill it with -Dpzbutter.devOn=key1,key2=value (true when no value is given).
     */
    private static volatile java.util.Map<String, String> devValues = devOn(System.getProperty("pzbutter.devOn", ""));

    static java.util.Map<String, String> devOn(String list) {
        return java.util.Arrays.stream(list.split(",")).map(e -> e.split("=", 2))
            .collect(java.util.stream.Collectors.toMap(e -> e[0], e -> e.length > 1 ? e[1] : "true", (x, y) -> x));   // a repeated name is fine
    }

    static void devValuesForTest(java.util.Map<String, String> values) { devValues = java.util.Map.copyOf(values); clearMemo(); }

    /** Watched diagnosis only (C-200): -Dpzbutter.devAllowUnsafe=key lifts one KNOWN_UNSAFE key for that launch; never set by a profile or the options page. */
    private static final java.util.Set<String> DEV_ALLOW_UNSAFE =
        java.util.Set.of(System.getProperty("pzbutter.devAllowUnsafe", "").split(","));

    /** C-280: the keys read from process start until the woven jar is decided or saved; the jar depends on exactly these (a key read later changes no class). */
    private static final java.util.Set<String> READ = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean track = true;

    /** Stops (false) or restarts (true, empty) the recording of keys read. */
    static void track(boolean on) { if (on) READ.clear(); track = on; }

    /** The keys read while recording, each with the value it answers now (sorted by key). */
    static java.util.Map<String, String> readValues() {
        var out = new java.util.TreeMap<String, String>();
        for (String key : READ) { String v = effective(key); if (v != null) out.put(key, v); }
        return out;
    }

    /**
     * The answer with the coordination forces set aside: premain forces keys for add-ons that Main then clears again (Lugli's opt mod is not loaded there),
     * so the woven jar's saved answers (taken after Main) are compared against this one.
     */
    static String effectiveUnforced(String key) { return effective(key, false); }

    /** What the key answers now, as text; null for a key outside the registry. */
    static String effective(String key) { return effective(key, true); }

    private static String effective(String key, boolean forces) {
        Keys.Key k = Keys.BY_NAME.get(key);
        if (k == null) return null;
        boolean t = track; track = false;   // reading the answer is not a read of the part under test
        try {
            return switch (k.type()) {
                case FLAG -> String.valueOf(flag(key, forces));
                case NUM -> String.valueOf(num(key, forces));
                case TEXT -> text(key, forces);
                case MODE -> mode(key, forces);
            };
        } finally { track = t; }
    }

    public static boolean flag(String key) { return flag(key, true); }

    private static boolean flag(String key, boolean forces) {
        Keys.Key k = Keys.BY_NAME.get(key);
        Gate g = gate(key, k, forces);
        if (g == Gate.OFF) return false;
        if (g == Gate.STOCK) return k != null && k.stockOn();
        String dev = devValues.get(key);
        if (dev != null) return bool(dev, ON_BY_DEFAULT.contains(key));
        if (k != null) {   // Plan 39: a part answers like its unit, a fix is always on; the file's line for either is ignored
            if (k.role() == Keys.Role.PART) return flag(k.unit().key(), forces);
            if (k.role() == Keys.Role.FIX) return true;
        }
        Object c = memo.get(key);
        if (!(c instanceof Boolean)) memo.put(key, c = bool(raw(key), ON_BY_DEFAULT.contains(key)));
        return (Boolean) c;
    }

    /** Old pz-butter keys that a horde module replaces; an explicitly set one governs its module (hordeArmed). */
    private static final java.util.Map<String, java.util.List<String>> HORDE_ALIASES = java.util.Map.of(
        "hordeSched", java.util.List.of("entityUpdateParallel", "entityUpdatePipeline", "schedulerClassifyParallel", "playerLosParallel"),
        "hordeAnim", java.util.List.of("animBonesParallel", "animBatchAsync", "zombieAnimDistantSkip", "zombieBoneSkipOffscreen", "lazyPose", "skinTransformsPrecompute"),
        "hordeRender", java.util.List.of("atlasBatch", "atlasBatchFlush", "hordeBatch"),
        "hordeBlood", java.util.List.of("bloodRebakeCoalesceMs"));

    /** A horde module's gate: the master switch, then the module key — unless the player set that key's old pz-butter key explicitly, which then governs (an explicit horde key always wins). */
    public static boolean hordeArmed(String module) {
        if (!flag("horde")) return false;
        String mk = "$horde:" + module;
        Object c = memo.get(mk);
        if (c instanceof Boolean b) return b;
        boolean res = flag(module);
        if (!explicit(module)) {
            List<String> aliases = HORDE_ALIASES.get(module);
            if (aliases != null)
                for (String a : aliases) {
                    String v = raw(a);
                    if (v != null && explicit(a)) { res = bool(v, true); break; }
                }
        }
        memo.put(mk, res);
        return res;
    }

    /** The player's file names the key: its own line or a token of the overrides line (resolved defaults do not count). */
    static boolean explicit(String key) {
        if (Training.overlay(key) != null) return true;
        if (props.getProperty(key) != null) return true;
        return overridesMap().containsKey(key);
    }

    /** A token of the overrides line that no registry key owns (an add-on item such as vpp.bake): "true" for +id, "false" for -id, else null. */
    static String overrideValue(String id) {
        return overridesMap().get(id);
    }

    /**
     * The value for a key: the one modProfile sets (performance, compatibility) for the key it owns, else the file's;
     * null when missing.
     */
    static String raw(String key) {
        String training = Training.overlay(key);   // aotTraining's run, in memory only
        if (training != null) return training;
        Properties p = props;
        String profile = resolved.get("modProfile");   // modsFeatures=false puts the profile back to stock too
        if (profile != null) {
            java.util.Map<String, String> m = switch (profile.trim().toLowerCase(Locale.ROOT)) {
                case "performance" -> Keys.PERFORMANCE;
                case "compatibility" -> Keys.COMPATIBILITY;
                default -> null;
            };
            if (m != null && m.containsKey(key)) {
                Keys.Key k = Keys.BY_NAME.get(key);
                String sw = k == null ? null : Overrides.groupSwitch(k.group());
                if (sw == null || bool(resolved.get(sw), true)) return m.get(key);   // a group switched off keeps its stock value
            }
        }
        String v = resolved.get(key);
        if (v == null) v = p.getProperty(key);
        String fill = Presets.bundle(resolved.get("preset")).get(key);
        if (fill != null && (v == null || v.trim().equals(Keys.BY_NAME.get(key).dflt()))) return fill;
        return v;   // ids outside the registry (mod:...) read the file as before
    }

    /** A number key, clamped to its Keys range; its Keys default when missing or unreadable. Unknown key: IllegalArgumentException. */
    public static int num(String key) { return num(key, true); }

    private static int num(String key, boolean forces) {
        Keys.Key k = Keys.BY_NAME.get(key);
        if (k == null) throw new IllegalArgumentException("unknown settings key " + key);
        int dflt = Integer.parseInt(k.dflt()), min = k.min(), max = k.max();
        Gate g = gate(key, k, forces);
        if (g != Gate.LIVE) {
            // forced or side-blocked: a key with a declared stock value answers stock (the value at which it changes nothing), so the part really is off (Lugli/Chad coordination)
            if (k.stock() != null) return Math.max(min, Math.min(max, Integer.parseInt(k.stock())));
            return Math.max(min, Math.min(max, dflt));
        }
        int n = dflt;
        String dev = devValues.get(key);
        if (dev != null && parseNum(dev) instanceof Integer dv) {
            n = dv;
        } else if (k.role() == Keys.Role.PARAM) {
            if (!flag(k.unit().key(), forces)) n = Integer.parseInt(k.stockValue());
        } else {
            Object c = memoNum.get(key);
            if (c == null) memoNum.put(key, c = parseNum(raw(key)));
            if (c instanceof Integer iv) n = iv;
        }
        return Math.max(min, Math.min(max, n));
    }

    private static Object parseNum(String v) {
        if (v == null) return ABSENT;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return ABSENT; }
    }

    /** A text key; its Keys default when missing. Unknown key: IllegalArgumentException. */
    public static String text(String key) { return text(key, true); }

    private static String text(String key, boolean forces) {
        Keys.Key k = Keys.BY_NAME.get(key);
        if (k == null) throw new IllegalArgumentException("unknown settings key " + key);
        String dflt = k.dflt();
        if (gate(key, k, forces) != Gate.LIVE) return k.stock() != null ? k.stock() : dflt;   // forced or side-blocked: the declared stock value, as num()
        String dev = devValues.get(key);
        if (dev != null) return dev.trim();
        if (k.role() == Keys.Role.PARAM) return flag(k.unit().key(), forces) ? dflt : k.stockValue();
        Object c = memoText.get(key);
        if (c == null) memoText.put(key, c = parseText(raw(key)));
        return c == ABSENT ? dflt : (String) c;
    }

    private static Object parseText(String v) { return v == null ? ABSENT : v.trim(); }

    /**
     * A MODE key's word: one of Keys.choices(key) (true/yes/1 and false/no/0 read as on and off where those are choices).
     * Gated (master switch, forced, unsafe, wrong side ...): the key's stock value. Missing or unrecognized: its default.
     * bootScreen also takes "off" (both boot screens off), which its dropdown does not list.
     */
    public static String mode(String key) { return mode(key, true); }

    private static String mode(String key, boolean forces) {
        Keys.Key k = Keys.BY_NAME.get(key);
        if (gate(key, k, forces) != Gate.LIVE) return k == null ? "off" : k.stockValue();
        String dev = devValues.get(key);
        if (dev != null) return parseChoice(key, k, dev);
        Object c = memoMode.get(key);
        if (c == null) memoMode.put(key, c = parseChoice(key, k, raw(key)));
        return (String) c;
    }

    private static String parseChoice(String key, Keys.Key k, String v) {
        String dflt = k == null ? "off" : k.dflt();
        if (v == null) return dflt;
        v = v.trim().toLowerCase(Locale.ROOT);
        List<String> choices = Keys.choices(key);
        switch (v) {
            case "true": case "yes": case "1": if (choices.contains("on")) return "on"; break;
            case "false": case "no": case "0": if (choices.contains("off")) return "off"; break;
            default:
        }
        if (choices.contains(v) || (v.equals("off") && key.equals("bootScreen"))) return v;
        return key.equals("modCompat") ? "off" : dflt;   // a misspelt modCompat stays off, as documented; the others take their default
    }

    /**
     * Does this key change anything compared with the unmodded game right now? False when the master switch is off or the key
     * is forced off; else its value differs from its stock value. A key outside the registry (mod:...) counts unless forced.
     */
    public static boolean active(String key) {
        if (!enabled || forced(key)) return false;
        Keys.Key k = Keys.BY_NAME.get(key);
        if (k == null) return true;
        return switch (k.type()) {
            case FLAG -> flag(key) != k.stockOn();
            case NUM -> num(key) != Integer.parseInt(k.stockValue());
            case MODE -> !mode(key).equals(k.stockValue());
            default -> !text(key).equals(k.stockValue());
        };
    }

    static boolean bool(Properties p, String key, boolean dflt) { return bool(p.getProperty(key), dflt); }

    static boolean bool(String v, boolean dflt) {
        if (v == null) return dflt;
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "true": case "yes": case "on": case "1": return true;
            case "false": case "no": case "off": case "0": return false;
            default: return dflt;
        }
    }

    /** UI metadata queries so LuaPatches does not reach past Settings into Keys. */
    static String uiDefault(String key) { Keys.Key k = key == null ? null : Keys.BY_NAME.get(key); return k == null ? null : k.dflt(); }
    static boolean uiDefaultBool(String key) { return "true".equals(uiDefault(key)); }
    private static final String PHYSICS_STEP_CHOICES = "0,60,100,120,144,200,240,300,400";

    static String uiChoices(String key) {
        Keys.Key k = key == null ? null : Keys.BY_NAME.get(key);
        if (k == null) return null;
        if ("physicsStepHz".equals(key)) return PHYSICS_STEP_CHOICES;
        int[] r = k.type() == Keys.Type.NUM && Keys.PAGE_EXTRA.contains(key) ? Keys.RANGE.get(key) : null;   // a small number is a dropdown of its range
        if (r != null) return java.util.stream.IntStream.rangeClosed(r[0], r[1]).mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(","));
        return k.type() == Keys.Type.MODE ? String.join(",", Keys.choices(k.name())) : null;
    }
    static String uiRows() { return Keys.pageRows(); }

    /** A boolean key's effective value as "true"/"false" (profile overrides and stock-on forced-offs included); null when the key is not boolean. */
    static String uiBoolean(String key) {
        if (key == null || !BOOLEAN_KEYS.contains(key)) return null;
        if (forced(key)) return Boolean.toString(STOCK_ON.contains(key));
        String raw = devValues.getOrDefault(key, raw(key));   // a run's devOn reaches the Lua features too, as flag() does
        return Boolean.toString(bool(raw, Boolean.parseBoolean(BOOLEAN_DEFAULTS.get(key))));
    }

    /**
     * setFromUi (Plan 19 Task 6): the options page's write. Only a boolean key with exactly "true"/"false" is
     * accepted: it is stored and the file is rewritten atomically (upgrade's .tmp + move), and the stored value
     * is returned. Anything else writes nothing; the old value is returned and the page shows it (Focus 4).
     * The in-memory switches (enabled, frameLog) are not touched: the change applies at the next start.
     */
    public static String setFromUi(String key, String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        File f = file;
        if (f != null && BOOLEAN_KEYS.contains(key) && (v.equals("true") || v.equals("false"))) {
            props.setProperty(key, v);
            for (String f2 : Keys.MERGED.getOrDefault(key, java.util.List.of())) props.setProperty(f2, v);
            fold(props);   // a key without a line of its own goes into overrides
            resolved = Overrides.resolve(props);
            clearMemo();   // a live key read after this must see the new value
            upgrade(f, props);
            return v;
        }
        Log.say("page: " + key + "=" + value + " rejected, keeping the old value");
        String old = uiBoolean(key);
        return old == null ? "false" : old;
    }

    /** A NUM key (clamped to its range) or a MODE key (one of its choices) as the page shows it; null for any other key. */
    static String uiValue(String key) {
        Keys.Key k = key == null ? null : Keys.BY_NAME.get(key);
        if (k == null) return null;
        String raw = raw(key);
        if (k.type() == Keys.Type.NUM) {
            int[] r = Keys.RANGE.get(key);
            if (r == null) return null;
            int n = Integer.parseInt(k.dflt());
            if (raw != null) { try { n = Integer.parseInt(raw.trim()); } catch (NumberFormatException e) { /* keeps the default, as num() does */ } }
            return Integer.toString(Math.max(r[0], Math.min(r[1], n)));
        }
        if (k.type() != Keys.Type.MODE) return null;
        return parseChoice(key, k, raw);
    }

    /**
     * setValueFromUi: the options page's write for a NUM or MODE key. A number is clamped to the key's range (digits with an optional
     * minus only); a mode must be one of its choices. The stored value comes back; anything else writes nothing and the old value comes
     * back, so the page shows it. Like setFromUi, the change applies at the next start.
     */
    public static String setValueFromUi(String key, String value) {
        File f = file;
        Keys.Key k = key == null ? null : Keys.BY_NAME.get(key);
        String v = value == null ? "" : value.trim(), stored = null;
        if (f != null && k != null) {
            int[] r = Keys.RANGE.get(key);
            if (k.type() == Keys.Type.NUM && r != null && v.matches("-?[0-9]+")) {
                long n;
                try { n = Long.parseLong(v); } catch (NumberFormatException e) { n = v.startsWith("-") ? Long.MIN_VALUE : Long.MAX_VALUE; }
                stored = Long.toString(Math.max(r[0], Math.min(r[1], n)));
            } else if (k.type() == Keys.Type.MODE && Keys.choices(key).contains(v.toLowerCase(Locale.ROOT))) {
                stored = v.toLowerCase(Locale.ROOT);
            }
        }
        if (stored != null) {
            props.setProperty(key, stored);
            fold(props);
            resolved = Overrides.resolve(props);
            clearMemo();
            upgrade(f, props);
            return stored;
        }
        Log.say("page: " + key + "=" + value + " rejected, keeping the old value");
        return uiValue(key);
    }
}

package pzbutter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * The saved jar's names, its list file (manifest: what the classes were made from) and the checks on it. Pure file work, no
 * Instrumentation: WovenJar (the runtime), WovenResources, VpPatches and the launcher read the same answers from here.
 */
public final class WovenManifest {
    private WovenManifest() {}

    /**
     * C-292: the saved jar takes two names in turn. A launch that saves a few classes again writes the other one, because the JVM keeps
     * the running jar open (Windows and Wine cannot replace an open file); the next launch deletes the pair it does not run from.
     */
    public static boolean isWovenName(String fileName) { return fileName.equals("woven.jar") || fileName.equals("woven-2.jar"); }

    /** The class path split into its entries (a Windows or Unix separator, as given). */
    static List<String> parseClasspath(String classPath, String separator) {
        return List.of(classPath.split(java.util.regex.Pattern.quote(separator)));
    }

    /** Viewpoint's build pin (VpPatches.pinJar): a file of ours, the saved jar under woven/ or the unsigned game copy under aot/. */
    public static boolean isPinnedJarPath(String fileName, String parentDirName) {
        return isWovenName(fileName) && parentDirName.equals("woven") || fileName.equals("game-unsigned.jar") && parentDirName.equals("aot");
    }

    static String otherName(String jarName) { return jarName.equals("woven.jar") ? "woven-2.jar" : "woven.jar"; }

    static String listName(String jarName) { return jarName.replace(".jar", ".txt"); }

    static boolean stillMatches(Path listFile) {
        try { return Files.isRegularFile(listFile) && stale(read(listFile)) == null; }
        catch (Exception x) { return false; }
    }

    /**
     * C-309: true when the saved jar holds classes that came from, or are patched by, mod jars (its manifest lists them). Those classes
     * call into the mod jar (viewpoint.Hooks into viewpoint.Compat), so the jars must be on the launcher class path whatever
     * wovenJarMods says; without them launch 2 dies at the menu with NoClassDefFoundError.
     */
    static boolean needsModJars(Path jarFile) {
        try { return !read(jarFile.resolveSibling(listName(jarFile.getFileName().toString()))).modJars().isEmpty(); }
        catch (Throwable t) { return false; }
    }

    /** The saved jar when the launcher may put it on the class path, else null. */
    static Path usableJar(Path dir) {
        if (stillMatches(dir.resolve("failed"))) return null;
        Path best = null;
        for (String n : new String[] {"woven.jar", "woven-2.jar"}) {
            Path j = dir.resolve(n);
            try {
                if (Files.isRegularFile(j) && stillMatches(dir.resolve(listName(n)))
                        && (best == null || Files.getLastModifiedTime(j).compareTo(Files.getLastModifiedTime(best)) > 0)) best = j;
            } catch (IOException io) { /* gone meanwhile */ }
        }
        return best;
    }

    /**
     * C-309 follow-up (R-310 native, 2026-12-15): usableJar, but only when every mod jar the saved classes call into is still allowed
     * on the launcher (same hash, mod active, approved). A woven class with a mod's advice inlined (ZomboidFileSystem with Build42ConsoleFixes)
     * dies with NoClassDefFoundError when that jar is left out, so the launch runs without the woven jar (and saves a fresh one).
     */
    static Path usableWithMods(Path dir) {
        Path j = usableJar(dir);
        if (j == null) return null;
        try {
            var m = read(j.resolveSibling(listName(j.getFileName().toString())));
            var need = new LinkedHashSet<>(m.modJars().keySet());
            need.addAll(m.mergedJars().keySet());
            if (need.isEmpty()) return j;
            var have = new LinkedHashSet<>(ModJars.forLauncher(dir));
            for (Path p : need)
                if (!have.contains(p)) { Log.say("wovenJar: not used, its classes need " + p.getFileName() + ", which the launcher leaves out"); return null; }
            return j;
        } catch (Throwable t) { return null; }
    }

    // ---- the jar and its list ----

    /**
     * inputs: what every class depends on (a change sends them all back). modJars and deps (C-292): the mod jars by hash, and for each
     * class the ones it depends on (its own jar, and the jar of every patch class aimed at it). targets: patch class to its target.
     */
    record Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game,
        Map<Path, String> mods, String runtime, Map<String, String> keys, Map<Path, String> modJars, Map<String, Set<Path>> deps, Map<String, String> targets,
        Set<String> applied, boolean unified, Map<Path, String> mergedJars, boolean luajitBaked) {
        Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game,
            Map<Path, String> mods, String runtime, Map<String, String> keys, Map<Path, String> modJars, Map<String, Set<Path>> deps, Map<String, String> targets,
            Set<String> applied) {
            this(classes, patches, inputs, settings, game, mods, runtime, keys, modJars, deps, targets, applied, false, Map.of(), false);
        }
        Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game, Map<Path, String> mods, String runtime, Map<String, String> keys) {
            this(classes, patches, inputs, settings, game, mods, runtime, keys, Map.of(), Map.of(), Map.of(), Set.of(), false, Map.of(), false);
        }
        Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game, Map<Path, String> mods, String runtime) {
            this(classes, patches, inputs, settings, game, mods, runtime, Map.of());
        }
    }

    static boolean isUnified(Path jarFile) {
        try { return read(jarFile.resolveSibling(listName(jarFile.getFileName().toString()))).unified(); }
        catch (Throwable t) { return false; }
    }

    static Set<Path> mergedJarsOf(Path jarFile) {
        try { return read(jarFile.resolveSibling(listName(jarFile.getFileName().toString()))).mergedJars().keySet(); }
        catch (Throwable t) { return Set.of(); }
    }

    static boolean hasBakedLuajit(Path jarFile) {
        try { return read(jarFile.resolveSibling(listName(jarFile.getFileName().toString()))).luajitBaked(); }
        catch (Throwable t) { return false; }
    }

    /** H2: a jar made with pz-luajit (shadowed classes left out) is not reused without it, nor the other way round. */
    static String runtime() { return Runtime.version() + " cpus=" + Runtime.getRuntime().availableProcessors() + (LuajitCoord.guarded() ? " pz-luajit" : "")
        + (ModCompat.stoodDown.isEmpty() ? "" : " standDown=" + String.join(",", ModCompat.stoodDown)); }

    /** zbConfig: ZombieBuddy's config.json, of which only the preload jars count; null when there is none. */
    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, java.util.Collection<String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig) throws Exception {
        write(jarFile, listFile, classes, patches, inputs, settings, game, zbConfig, Map.of());
    }

    /** keys: the settings the classes depend on with their answers; when given, they replace the whole-file settings hash (C-280: an option no class depends on costs no dump launch). */
    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, java.util.Collection<String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig, Map<String, String> keys) throws Exception {
        write(jarFile, listFile, classes, patches, inputs, settings, game, zbConfig, keys, Set.of());
    }

    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, java.util.Collection<String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig, Map<String, String> keys, Set<String> applied) throws Exception {
        var targets = new java.util.LinkedHashMap<String, String>();
        for (String p : patches) targets.put(p, null);
        write(jarFile, listFile, classes, targets, inputs, settings, game, zbConfig, keys, Map.of(), applied);
    }

    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, Map<String, String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig, Map<String, String> keys, Map<String, Set<Path>> deps, Set<String> applied) throws Exception {
        write(jarFile, listFile, classes, patches, inputs, settings, game, zbConfig, keys, deps, applied, false, Set.of(), false);
    }

    /** Full writer: when {@code unified} is true, {@code jarFile} is assumed already written by {@link WovenUnified#build}; otherwise writes {@code classes} into {@code jarFile}. */
    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, Map<String, String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig, Map<String, String> keys, Map<String, Set<Path>> deps, Set<String> applied,
            boolean unified, Set<Path> mergedJars, boolean luajitBaked) throws Exception {
        Files.createDirectories(jarFile.getParent());
        Files.deleteIfExists(listFile);   // no list, no use: written last
        if (!unified) {
            Path part = jarFile.resolveSibling(jarFile.getFileName() + ".part");
            try (var out = new JarOutputStream(Files.newOutputStream(part))) {
                out.setLevel(java.util.zip.Deflater.NO_COMPRESSION);   // faster dump AND faster classload at boot
                for (var e : new TreeMap<>(classes).entrySet()) {
                    out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                    out.write(e.getValue());
                    out.closeEntry();
                }
            }
            Files.move(part, jarFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        var lines = new ArrayList<String>();
        lines.add("game\t" + game);
        lines.add("runtime\t" + runtime());
        if (unified) lines.add("unified\t1");
        if (luajitBaked) lines.add("luajit-baked\t1");
        for (Path p : inputs) lines.add("input\t" + hash(p) + "\t" + p);
        if (mergedJars != null) for (Path p : mergedJars) lines.add("mergedjar\t" + hash(p) + "\t" + p);
        if (keys.isEmpty() && settings != null) lines.add("settings\t" + settingsHash(settings) + "\t" + settings);
        keys.forEach((k, v) -> lines.add("key\t" + k + "\t" + v));
        if (zbConfig != null) lines.add("mods\t" + modsHash(zbConfig) + "\t" + zbConfig);
        var index = new HashMap<Path, Integer>();
        for (String c : new java.util.TreeSet<>(classes.keySet()))
            for (Path p : deps.getOrDefault(c, Set.of()))
                if (!index.containsKey(p)) { index.put(p, index.size()); lines.add("modjar\t" + index.get(p) + "\t" + hash(p) + "\t" + p); }
        for (String c : new java.util.TreeSet<>(classes.keySet())) {
            var ids = new java.util.StringJoiner(",");
            for (Path p : deps.getOrDefault(c, Set.of())) ids.add(String.valueOf(index.get(p)));
            lines.add("class\t" + c + (ids.length() == 0 ? "" : "\t" + ids));
        }
        patches.forEach((p, t) -> lines.add("patch\t" + p + (t == null ? "" : "\t" + t)));
        for (String x : new java.util.TreeSet<>(applied)) lines.add("applied\t" + x);
        Files.write(listFile, lines, StandardCharsets.UTF_8);
    }

    /** Plan lua-bake-cache task 6: the compiled-Lua classes this jar carries (their own `lua` list lines). */
    static Set<String> luaClasses(Path listFile) throws IOException {
        Set<String> out = new java.util.TreeSet<>();
        if (!Files.isRegularFile(listFile)) return out;
        for (String line : Files.readAllLines(listFile, StandardCharsets.UTF_8)) if (line.startsWith("lua\t")) out.add(line.substring(4));
        return out;
    }

    /**
     * Adds compiled-Lua classes (internal name to bytes) to the jar and names them in the list. The list is deleted first and written last, so a
     * cut-short rewrite leaves a jar without a list, which the next launch discards (a normal start).
     */
    static void addLuaClasses(Path jarFile, Path listFile, Map<String, byte[]> add) throws Exception { addLuaClasses(jarFile, listFile, add, false); }

    /** dropOld: the compiled classes already in the jar come from another generation of the compiler; they go, only add stays. */
    static void addLuaClasses(Path jarFile, Path listFile, Map<String, byte[]> add, boolean dropOld) throws Exception {
        Map<String, byte[]> all = new TreeMap<>();
        try (var jf = new JarFile(jarFile.toFile(), false)) {
            for (var en = jf.entries(); en.hasMoreElements();) {
                JarEntry e = en.nextElement();
                if (!e.getName().endsWith(".class")) continue;
                try (var in = jf.getInputStream(e)) { all.put(e.getName().substring(0, e.getName().length() - 6), in.readAllBytes()); }
            }
        }
        List<String> old = Files.readAllLines(listFile, StandardCharsets.UTF_8);
        Set<String> lua = luaClasses(listFile);
        if (dropOld) { all.keySet().removeAll(lua); lua.clear(); }
        lua.addAll(add.keySet());
        all.putAll(add);
        Files.delete(listFile);
        Path part = jarFile.resolveSibling(jarFile.getFileName() + ".part");
        try (var out = new JarOutputStream(Files.newOutputStream(part))) {
            out.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
            for (var e : all.entrySet()) {
                out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        Files.move(part, jarFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var lines = new ArrayList<String>();
        for (String l : old) if (!l.startsWith("lua\t")) lines.add(l);
        for (String c : lua) lines.add("lua\t" + c);
        Files.write(listFile, lines, StandardCharsets.UTF_8);
    }

    /**
     * Ping-pong safe version of {@link #addLuaClasses} for a running JVM (Windows/Proton cannot overwrite an open jar):
     * writes the merged jar to {@code otherName(runningJar)} with any extra resource entries (e.g. serialized Lua prototypes),
     * writes its new manifest, and removes {@code runningList} so the next launch switches cleanly to the new jar.
     */
    static Path addLuaEntriesNext(Path runningJar, Path runningList, Map<String, byte[]> luaClasses, Map<String, byte[]> extraResources, boolean dropOld) throws Exception {
        String nextName = otherName(runningJar.getFileName().toString());
        Path nextJar = runningJar.resolveSibling(nextName);
        Path nextList = runningJar.resolveSibling(listName(nextName));
        List<String> oldLines = Files.readAllLines(runningList, StandardCharsets.UTF_8);
        Set<String> oldLua = luaClasses(runningList);
        Set<String> drop = new java.util.HashSet<>();
        if (dropOld) {
            for (String c : oldLua) drop.add(c + ".class");
            oldLua.clear();
        }
        Map<String, byte[]> add = new TreeMap<>();
        if (luaClasses != null) {
            for (var e : luaClasses.entrySet()) {
                oldLua.add(e.getKey());
                add.put(e.getKey() + ".class", e.getValue());
            }
        }
        if (extraResources != null) add.putAll(extraResources);
        Files.deleteIfExists(nextList);
        WovenUnified.copyWithAdditions(runningJar, nextJar, add, drop);
        var lines = new ArrayList<String>();
        for (String l : oldLines) if (!l.startsWith("lua\t")) lines.add(l);
        for (String c : oldLua) lines.add("lua\t" + c);
        Files.write(nextList, lines, StandardCharsets.UTF_8);
        Files.deleteIfExists(runningList);
        return nextJar;
    }

    static Manifest read(Path listFile) throws IOException {
        var classes = new java.util.HashSet<String>();
        var patches = new java.util.HashSet<String>();
        var applied = new java.util.HashSet<String>();
        var inputs = new java.util.LinkedHashMap<Path, String>();
        var settings = new java.util.LinkedHashMap<Path, String>();
        var mods = new java.util.LinkedHashMap<Path, String>();
        var keys = new java.util.TreeMap<String, String>();
        var modJars = new java.util.LinkedHashMap<Path, String>();
        var mergedJars = new java.util.LinkedHashMap<Path, String>();
        var byIndex = new HashMap<String, Path>();
        var deps = new HashMap<String, Set<Path>>();
        var targets = new HashMap<String, String>();
        Path game = null;
        String runtime = null;
        boolean unified = false, luajitBaked = false;
        for (String line : Files.readAllLines(listFile, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t");
            switch (f[0]) {
                case "game" -> game = Path.of(f[1]);
                case "runtime" -> runtime = f[1];
                case "unified" -> unified = "1".equals(f[1]);
                case "luajit-baked" -> luajitBaked = "1".equals(f[1]);
                case "input" -> inputs.put(Path.of(f[2]), f[1]);
                case "mergedjar" -> mergedJars.put(Path.of(f[2]), f[1]);
                case "settings" -> settings.put(Path.of(f[2]), f[1]);
                case "mods" -> mods.put(Path.of(f[2]), f[1]);
                case "key" -> keys.put(f[1], f.length > 2 ? f[2] : "");
                case "modjar" -> { Path p = Path.of(f[3]); byIndex.put(f[1], p); modJars.put(p, f[2]); }
                case "class" -> {
                    classes.add(f[1]);
                    if (f.length > 2) {
                        var d = new java.util.HashSet<Path>();
                        for (String i : f[2].split(",")) { Path p = byIndex.get(i); if (p == null) throw new IOException("unknown mod jar: " + line); d.add(p); }
                        deps.put(f[1], d);
                    }
                }
                case "lua" -> { }   // compiled-Lua classes of the luaJit cache: not game classes, never served as such
                case "patch" -> { patches.add(f[1]); if (f.length > 2) targets.put(f[1], f[2]); }
                case "applied" -> applied.add(f[1]);
                default -> throw new IOException("unknown line: " + line);
            }
        }
        if (game == null || runtime == null || classes.isEmpty()) throw new IOException("incomplete list");
        return new Manifest(classes, patches, inputs, settings, game, mods, runtime, keys, modJars, deps, targets, applied, unified, mergedJars, luajitBaked);
    }

    /** The keys the coordinators (Lugli, Chad) may switch off at main, after this premain check. */
    static Set<String> coordinatedLater() {
        return Settings.coordinatedKeys();
    }

    /** Why the jar no longer matches what it was made from, or null. */
    static String stale(Manifest m) {
        if (!m.runtime().equals(runtime())) return "Java or the core count changed";
        String why = changed(m.inputs(), WovenManifest::hash, null);
        if (why == null) why = changed(m.settings(), WovenManifest::settingsHash, "the settings changed");
        if (why == null) {
            var later = coordinatedLater();
            for (var e : m.keys().entrySet()) {
                // R-310b (2026-12-17): LugliCoord.main and ChadCoord force their keys off after premain, so the dump at the first frame
                // saved "false" where this premain check still reads "true" (findItemOnce); both sides reach the same answer by the first frame
                if (e.getValue().equals("false") && later.contains(e.getKey())) continue;
                if (!e.getValue().equals(String.valueOf(Settings.effective(e.getKey()))) && !e.getValue().equals(String.valueOf(Settings.effectiveUnforced(e.getKey())))) { why = "setting " + e.getKey() + " changed"; break; }
            }
        }
        if (why == null) why = changed(m.mergedJars(), WovenManifest::hash, null);
        if (why == null) why = changed(m.mods(), WovenManifest::modsHash, "ZombieBuddy's preload mods changed");
        return why;
    }

    /** C-292: the classes whose mod jar changed or cannot be read; the rest still serve. */
    static Set<String> staleClasses(Manifest m) {
        var bad = new java.util.HashSet<Path>();
        m.modJars().forEach((p, h) -> {
            try { if (!hash(p).equals(h)) bad.add(p); }
            catch (Exception x) { bad.add(p); }
        });
        var out = new java.util.TreeSet<String>();
        if (!bad.isEmpty()) m.deps().forEach((c, ps) -> { for (Path p : ps) if (bad.contains(p)) { out.add(c); break; } });
        return out;
    }

    private interface Hasher { String of(Path p) throws Exception; }

    private static String changed(Map<Path, String> saved, Hasher hasher, String why) {
        for (var e : saved.entrySet()) {
            try {
                if (!hasher.of(e.getKey()).equals(e.getValue())) return why != null ? why : e.getKey().getFileName() + " changed";
            } catch (Exception x) {
                return e.getKey().getFileName() + " cannot be read";
            }
        }
        return null;
    }

    /** Every setting line but two that change no class: the check key, and the training key, which a training run unticks itself. */
    private static String settingsHash(Path p) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        for (String line : Files.readAllLines(p, StandardCharsets.ISO_8859_1))
            if (!line.startsWith("#") && !line.isBlank() && !line.startsWith("devWovenCheck=") && !line.startsWith("aotTraining="))
                sha.update((line.strip() + "\n").getBytes(StandardCharsets.ISO_8859_1));
        return HexFormat.of().formatHex(sha.digest());
    }

    private static final java.util.regex.Pattern JAR_PATH = java.util.regex.Pattern.compile("\"jarPath\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private static String modsHash(Path zbConfig) throws Exception {
        var jars = new java.util.TreeSet<String>();
        var m = JAR_PATH.matcher(Files.readString(zbConfig, StandardCharsets.UTF_8));
        while (m.find()) jars.add(m.group(1));
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("\n", jars).getBytes(StandardCharsets.UTF_8)));
    }

    /** A jar by its directory (each entry's name, size and CRC: the 140 MB game jar costs milliseconds), another file by its bytes. */
    static String hash(Path p) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var zip = new java.util.zip.ZipFile(p.toFile())) {
            StringBuilder sb = new StringBuilder(128);
            var en = zip.entries();
            while (en.hasMoreElements()) {
                var e = en.nextElement();
                sb.setLength(0);
                sb.append(e.getName()).append('|').append(e.getSize()).append('|').append(e.getCrc()).append('\n');
                byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
                sha.update(bytes);
            }
        } catch (java.util.zip.ZipException notAJar) {
            try (var in = Files.newInputStream(p)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }
}

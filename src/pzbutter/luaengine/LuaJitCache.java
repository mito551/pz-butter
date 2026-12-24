package pzbutter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * luaJit compiled-Lua cache (C-172 Task 7, C-261): the classes one session compiled go into {@code Zomboid/pzbutter/luajit/luajit.jar};
 * later sessions append that jar to the system class path (or the AOT launcher form already put it there, so the AOT cache can
 * hold them) and load the classes instead of compiling. No woven jar needed. Written once, at JVM exit, when at least
 * {@link #minToSave} classes were compiled; then the jar is frozen until the generation changes. {@code luajit.list} is written
 * last: line 1 is {@code gen <generation>}, then one {@code class <internal name>} line per class. A class is used only when its KEY field equals
 * the live key (the key is the SHA-256 of the function's code, constants and shape), so no collision can run wrong code.
 */
final class LuaJitCache {
    private LuaJitCache() {}

    static final String JAR = "luajit.jar", JAR2 = "luajit-2.jar", LIST = "luajit.list";
    /** A save into an existing jar needs this many classes the jar does not hold yet (every save makes the AOT cache record again). */
    static volatile int minNew = 20;
    /** Keys the compiler declined (too big or not understood): this generation and this session. Never retried. */
    private static final Set<String> declinedKeys = ConcurrentHashMap.newKeySet();
    static volatile int minToSave = 20;   // R-212: S9 compiles 41-44 classes, so 50 never saved; below 20 a menu-only run would freeze an empty cache
    /** The bytes of every class compiled this session; kept only while the cache may still be written. */
    static volatile boolean keep;
    static final ConcurrentHashMap<String, byte[]> kept = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<String, byte[]> keptResources = new ConcurrentHashMap<>();
    static final AtomicInteger hits = new AtomicInteger();
    /** Where classes are loaded from; tests point it at a loader that has luajit.jar. */
    static volatile ClassLoader loader = LuaJit.class.getClassLoader();
    private static volatile Set<String> names;    // null: not read yet
    private static volatile boolean exitHook;
    /** The compiled classes in the served woven jar were made by another compiler generation: not used, replaced at the next save. */
    private static volatile boolean wovenStale;
    /** Test seam: the cache folder; null is Zomboid/pzbutter/luajit. */
    static volatile Path dir;

    /** Test seam: the woven jar's folder; null is Zomboid/pzbutter/woven. */
    static volatile Path wovenDir;

    private static Path woven() { Path d = wovenDir; return d != null ? d : Dirs.out("woven").toPath(); }

    /** The woven jar this launch serves (woven.jar or woven-2.jar, first on the class path) when its list exists beside it, else null. */
    static Path wovenJar() {
        String cp = System.getProperty("java.class.path", "");
        if (!WovenJar.servedBy(cp, java.io.File.pathSeparator)) return null;
        String name = cp.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator), 2)[0].replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        Path jar = woven().resolve(name);
        return Files.isRegularFile(wovenList(jar)) ? jar : null;
    }

    private static Path wovenList(Path jar) { return jar.resolveSibling(jar.getFileName().toString().replace(".jar", ".txt")); }

    /** The compiled classes live in the served woven jar (plan lua-bake-cache task 6). */
    static boolean wovenServes() { return wovenJar() != null; }

    static void reset() { wovenDir = null; wovenStale = false; names = null; kept.clear(); keptResources.clear(); keptBytes.set(0); declinedKeys.clear(); hits.set(0); keep = false; minToSave = 20; minNew = 20; loader = LuaJit.class.getClassLoader(); dir = null; }

    static Path folder() { Path d = dir; return d != null ? d : Dirs.out("luajit").toPath(); }

    /** Game jar and PZ Butter jar (the compiler's, never the woven copy): either changed, the compiled classes may no longer fit. */
    // ponytail: no separate compiler format number, our jar's hash covers every compiler change
    static String generation() throws Exception {
        String s = "game\t" + jarHash(Path.of(System.getProperty("user.dir", "."), "projectzomboid.jar"))
            + "\npzbutter\t" + jarHash(ownJar());
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static String jarHash(Path p) throws Exception { return p != null && Files.isRegularFile(p) ? WovenManifest.hash(p) : "none " + p; }

    private static Path ownJar() throws Exception {
        var cs = LuaJitCompiler.class.getProtectionDomain().getCodeSource();
        return cs == null || cs.getLocation() == null ? null : Path.of(cs.getLocation().toURI());
    }

    /** Puts luajit.jar on the system class path, where our own classes are (the compiled ones call package-private LuaJitOps). */
    private static void attach(Path jar) throws IOException {
        if (System.getProperty("java.class.path", "").contains(jar.toString())) return;   // the AOT launcher form put it there
        var inst = ZbAccess.instrumentation();
        if (inst == null || loader != ClassLoader.getSystemClassLoader()) throw new IllegalStateException("luajit.jar cannot join the class path of " + loader);
        inst.appendToSystemClassLoaderSearch(new java.util.jar.JarFile(jar.toFile()));
    }

    static String sha256(Path file) throws IOException {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Both files exist: the launcher may put the jar on the class path. */
    static boolean usable(Path folder) { return Files.isRegularFile(jarOf(folder)) && Files.isRegularFile(folder.resolve(LIST)); }

    /** The jar luajit.list names (a "jar" line), else luajit.jar. A launch holds its jar open, and Windows will not replace an open file, so a save writes the other name. */
    static Path jarOf(Path folder) {
        try {
            for (String l : Files.readAllLines(folder.resolve(LIST), StandardCharsets.UTF_8)) {
                if (l.startsWith("jar\t")) { String n = l.substring(4); if (n.equals(JAR) || n.equals(JAR2)) return folder.resolve(n); }
            }
        } catch (IOException | RuntimeException e) { /* no list: the plain name */ }
        return folder.resolve(JAR);
    }

    static void discard(Path folder) {
        for (String f : new String[] {LIST, JAR, JAR2}) {
            try { Files.deleteIfExists(folder.resolve(f)); } catch (IOException e) { Log.say("luaJit: " + f + " stays for now: " + e); }
        }
    }

    /** Reads the name set for this generation; files of another generation are deleted. */
    static void open(Path folder, String gen) {
        Set<String> out = new HashSet<>();
        try {
            Path list = folder.resolve(LIST);
            if (Files.isRegularFile(list)) {
                List<String> lines = Files.readAllLines(list, StandardCharsets.UTF_8);
                if (!lines.isEmpty() && lines.get(0).equals("gen\t" + gen)) {
                    for (int i = 1; i < lines.size(); i++) {
                        String l = lines.get(i);
                        if (l.startsWith("class\t")) out.add(l.substring(6));
                        else if (l.startsWith("declined\t")) declinedKeys.add(l.substring(9));
                    }
                } else discard(folder);
            }
        } catch (IOException | RuntimeException e) {
            Log.say("luaJit: the cache cannot be read: " + e);
            out.clear();
        }
        names = out;
    }

    /** The cached compiled class for this key, or null. */
    static LuaJitCompiled lookup(String key) {
        Set<String> n = names;
        if (n == null || n.isEmpty()) return null;
        String internal = LuaJitCompiler.className(key);
        if (!n.contains(internal)) return null;
        try {
            Class<?> c = Class.forName(internal.replace('/', '.'), true, loader);
            if (!key.equals(c.getField("KEY").get(null))) return null;
            LuaJitCompiled out = (LuaJitCompiled) c.getDeclaredConstructor().newInstance();
            hits.incrementAndGet();
            return out;
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;   // not in the jar after all: compile it
        }
    }

    /** Production: the first use reads the cache of this generation, or keeps bytes to write one at exit. */
    static void ensure() {
        if (names != null || keep) return;
        synchronized (LuaJitCache.class) {
            if (names != null || keep) return;
            try {
                if (LuajitCoord.active()) { names = Set.of(); return; }   // pz-luajit runs the Lua: no Kahlua prototypes to cache
                Path folder = folder();
                String gen = generation();
                open(folder, gen);
                if (wovenServes()) {
                    // the woven jar is checked against the game and PZ Butter jars as a whole, but the compiler may have changed: only luajit.list's
                    // generation line says which compiler made the classes in it
                    Path lj = folder.resolve(LIST);
                    boolean sameGen = Files.isRegularFile(lj) && Files.readAllLines(lj, StandardCharsets.UTF_8).stream().findFirst().orElse("").equals("gen\t" + gen);
                    Set<String> inJar = WovenManifest.luaClasses(wovenList(wovenJar()));
                    wovenStale = !sameGen && !inJar.isEmpty();
                    open(folder, gen);   // declined keys; a luajit.jar of another generation goes
                    Set<String> all = new HashSet<>(names);
                    if (!wovenStale) all.addAll(inJar);
                    names = all;
                    keep = true;
                    if (!exitHook) { exitHook = true; Threads.onExit(() -> save(folder, gen), "pzb-luajit-save"); }
                    return;
                }
                boolean have = usable(folder);
                if (have) attach(jarOf(folder));
                else {
                    discard(folder);   // a jar without its list (exit cut short) would block every later save
                    names = Set.of();
                }
                keep = true;   // a cache that exists still grows: save merges what this session compiled
                if (!exitHook) { exitHook = true; Threads.onExit(() -> save(folder, gen), "pzb-luajit-save"); }
            } catch (Throwable t) {
                names = Set.of();
                Log.say("luaJit: no cache this launch: " + t);
            }
        }
    }

    /** The cache of this generation holds the class for this key (listed, not yet loaded). */
    static boolean has(String key) {
        Set<String> n = names;
        return n != null && n.contains(LuaJitCompiler.className(key));
    }

    static void declined(String key) { declinedKeys.add(key); }

    static boolean wasDeclined(String key) { return declinedKeys.contains(key); }

    /** Called when a class is compiled. */
    static final java.util.concurrent.atomic.AtomicLong keptBytes = new java.util.concurrent.atomic.AtomicLong();

    static void compiled(String internalName, byte[] bytes) { if (keep && kept.put(internalName, bytes) == null) keptBytes.addAndGet(bytes.length); }

    /** Records per-file LuaBundle classes and serialized Prototype/index resources for the next ping-pong woven jar save. */
    static void recordBundles(java.util.Map<String, byte[]> classes, java.util.Map<String, byte[]> resources) {
        if (!keep) return;
        if (classes != null) classes.forEach(LuaJitCache::compiled);
        if (resources != null) resources.forEach((k, v) -> {
            if (keptResources.put(k, v) == null) keptBytes.addAndGet(v.length);
        });
    }

    /**
     * Writes luajit.jar, then luajit.list. An existing jar of this generation is read first and the new classes are added to it, so
     * sessions with other mod lists add theirs; it is rewritten only when at least {@link #minNew} classes are new. A cut-short write
     * leaves the old pair in place (the jar moves in whole; the list is written last).
     */
    static boolean save(Path folder, String gen) {
        try {
            if (wovenServes()) return saveWoven(folder, gen);
            Path cur = jarOf(folder);
            Path jar = folder.resolve(cur.getFileName().toString().equals(JAR) ? JAR2 : JAR);   // the one this launch does not hold open
            java.util.TreeMap<String, byte[]> all = new java.util.TreeMap<>();
            boolean had = usable(folder);
            if (had) {
                try (var jf = new java.util.jar.JarFile(cur.toFile())) {
                    for (var en = jf.entries(); en.hasMoreElements();) {
                        JarEntry e = en.nextElement();
                        if (!e.getName().endsWith(".class")) continue;
                        try (var in = jf.getInputStream(e)) { all.put(e.getName().substring(0, e.getName().length() - 6), in.readAllBytes()); }
                    }
                }
            }
            int added = 0;
            for (var e : kept.entrySet()) if (all.put(e.getKey(), e.getValue()) == null) added++;
            if (had ? added < minNew : kept.size() < minToSave) {
                Log.say("luaJit: cache not saved, " + added + " new of " + kept.size() + " compiled, need " + (had ? minNew : minToSave));
                return false;
            }
            Path part = folder.resolve(jar.getFileName() + ".part");
            Files.createDirectories(folder);
            try (var out = new JarOutputStream(Files.newOutputStream(part))) {
                for (var e : all.entrySet()) {
                    out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                    out.write(e.getValue());
                    out.closeEntry();
                }
            }
            Files.move(part, jar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            var lines = new ArrayList<String>();
            lines.add("gen\t" + gen);
            lines.add("jar\t" + jar.getFileName());
            for (String c : all.keySet()) lines.add("class\t" + c);
            for (String k : new java.util.TreeSet<>(declinedKeys)) lines.add("declined\t" + k);
            Files.write(folder.resolve(LIST), lines, StandardCharsets.UTF_8);
            Log.say("luaJit: saved " + all.size() + " compiled classes (" + added + " new) to " + jar);
            return true;
        } catch (Throwable t) {
            Log.say("luaJit: the cache was not saved: " + t);
            return false;
        }
    }

    /** The woven jar carries the classes; writes to the ping-pong partner (woven.jar <-> woven-2.jar) so Windows/Proton never overwrites an open jar. */
    private static boolean saveWoven(Path folder, String gen) throws Exception {
        Path wj = wovenJar(), wl = wovenList(wj);
        Set<String> old = wovenStale ? Set.of() : WovenManifest.luaClasses(wl);
        int added = 0;
        for (String k : kept.keySet()) if (!old.contains(k)) added++;
        int need = old.isEmpty() ? minToSave : minNew;
        if (added < need && keptResources.isEmpty()) { Log.say("luaJit: woven cache not grown, " + added + " new, need " + need); return false; }
        java.util.Map<String, byte[]> res = keptResources.isEmpty() ? null : new java.util.TreeMap<>(keptResources);
        Path next = WovenManifest.addLuaEntriesNext(wj, wl, new java.util.TreeMap<>(kept), res, wovenStale);
        var lines = new ArrayList<String>();
        lines.add("gen\t" + gen);
        for (String k : new java.util.TreeSet<>(declinedKeys)) lines.add("declined\t" + k);
        Files.createDirectories(folder);
        Files.write(folder.resolve(LIST), lines, StandardCharsets.UTF_8);
        Log.say("luaJit: " + added + " compiled classes and " + keptResources.size() + " bundle resources added to " + next + " (ping-pong safe)");
        return true;
    }
}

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
 * luaJit compiled-Lua cache (C-172 Task 7): the classes one session compiled go into {@code luajit.jar} beside the woven jar, and
 * the launcher puts that jar on the class path, so later sessions load them (and the AOT cache can hold them) instead of
 * compiling. Written once, at JVM exit, only when the woven jar is being served and at least {@link #minToSave} classes were
 * compiled; then the jar is frozen until the woven jar is rebuilt. {@code luajit.list} is written last: line 1 is {@code woven
 * <sha256 of woven.txt>}, then one {@code class <internal name>} line per class. A class is used only when its KEY field equals
 * the live key (the key is the SHA-256 of the function's code, constants and shape), so no collision can run wrong code.
 */
final class LuaJitCache {
    private LuaJitCache() {}

    static final String JAR = "luajit.jar", LIST = "luajit.list";
    static volatile int minToSave = 20;   // R-212: S9 compiles 41-44 classes, so 50 never saved; below 20 a menu-only run would freeze an empty cache
    /** The bytes of every class compiled this session; kept only while the cache may still be written. */
    static volatile boolean keep;
    static final ConcurrentHashMap<String, byte[]> kept = new ConcurrentHashMap<>();
    static final AtomicInteger hits = new AtomicInteger();
    /** Where classes are loaded from; tests point it at a loader that has luajit.jar. */
    static volatile ClassLoader loader = LuaJit.class.getClassLoader();
    private static volatile Set<String> names;    // null: not read yet
    private static volatile boolean exitHook;

    static void reset() { names = null; kept.clear(); hits.set(0); keep = false; minToSave = 20; loader = LuaJit.class.getClassLoader(); }

    static String sha256(Path file) throws IOException {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Both files exist: the launcher may put the jar on the class path. */
    static boolean usable(Path folder) { return Files.isRegularFile(folder.resolve(JAR)) && Files.isRegularFile(folder.resolve(LIST)); }

    static void discard(Path folder) {
        for (String f : new String[] {LIST, JAR}) {
            try { Files.deleteIfExists(folder.resolve(f)); } catch (IOException e) { Log.say("luaJit: " + f + " stays for now: " + e); }
        }
    }

    /** Reads the name set for this woven generation; files of another generation are deleted. */
    static void open(Path folder, String wovenHash) {
        Set<String> out = new HashSet<>();
        try {
            Path list = folder.resolve(LIST);
            if (Files.isRegularFile(list)) {
                List<String> lines = Files.readAllLines(list, StandardCharsets.UTF_8);
                if (!lines.isEmpty() && lines.get(0).equals("woven\t" + wovenHash)) {
                    for (int i = 1; i < lines.size(); i++) if (lines.get(i).startsWith("class\t")) out.add(lines.get(i).substring(6));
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

    /** Production: the first use reads the cache of the served woven jar, or (a dump or plain launch) keeps bytes to write one. */
    static void ensure() {
        if (names != null || keep) return;
        synchronized (LuaJitCache.class) {
            if (names != null || keep) return;
            try {
                Path folder = WovenJar.servedFolder();
                if (folder == null) { names = Set.of(); return; }
                String hash = WovenJar.servedListHash();
                open(folder, hash);
                if (!Files.isRegularFile(folder.resolve(JAR))) {
                    keep = true;
                    if (!exitHook) { exitHook = true; Threads.onExit(() -> save(folder, hash), "pzb-luajit-save"); }
                }
            } catch (Throwable t) {
                names = Set.of();
                Log.say("luaJit: no cache this launch: " + t);
            }
        }
    }

    /** Called when a class is compiled. */
    static void compiled(String internalName, byte[] bytes) { if (keep) kept.put(internalName, bytes); }

    /** Writes luajit.jar, then luajit.list; once. False when a condition fails. */
    static boolean save(Path folder, String wovenHash) {
        try {
            if (Files.isRegularFile(folder.resolve(JAR))) return false;
            if (kept.size() < minToSave) { Log.say("luaJit: cache not saved, " + kept.size() + " classes compiled, need " + minToSave); return false; }
            Path part = folder.resolve(JAR + ".part");
            Files.createDirectories(folder);
            try (var out = new JarOutputStream(Files.newOutputStream(part))) {
                for (var e : new java.util.TreeMap<>(kept).entrySet()) {
                    out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                    out.write(e.getValue());
                    out.closeEntry();
                }
            }
            Files.move(part, folder.resolve(JAR), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            var lines = new ArrayList<String>();
            lines.add("woven\t" + wovenHash);
            for (String c : new java.util.TreeSet<>(kept.keySet())) lines.add("class\t" + c);
            Files.write(folder.resolve(LIST), lines, StandardCharsets.UTF_8);
            Log.say("luaJit: saved " + kept.size() + " compiled classes to " + folder.resolve(JAR));
            return true;
        } catch (Throwable t) {
            Log.say("luaJit: the cache was not saved: " + t);
            return false;
        }
    }
}

package pzbutter;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * zbScanCache (Plan 30 Task 5, spec 6.11.2): ZombieBuddy's {@code PatchEngine.collectPatches(pkg, loader)} scans a mod's jar with
 * ClassGraph. Besides the patch class list, the scan has two effects: the {@code @LuaClass} classes get {@code Exposer.exposeClass(cls, name)}
 * and the package's classes with a global Lua method get {@code Exposer.addClassWithGlobalLuaMethod(cls)}. A miss runs the scan and records all
 * three (the two effects through prefix sites on those two methods); a hit loads the same classes by name from the same loader and replays the
 * two effects in the stock order. The signature check and jar hash are not touched: the key is the jars' own SHA-256.
 * Public with public static methods: ZombieBuddy's classes call them.
 */
public final class ZbScan {
    private ZbScan() {}

    static final Guard guard = new Guard("zbScanCache");

    /** The scan's result: patch class names in order, (class, Lua name) of each exposeClass call, classes of each addClassWithGlobalLuaMethod call, every class of the package. */
    record Entry(List<String> patches, List<String[]> lua, List<String> globals, List<String> all) {}

    // Seams: the real ZombieBuddy by default; the test swaps them.
    static volatile Supplier<List<Path>> classpath = ZbScan::realClasspath;
    static volatile Supplier<String> zbSha = ZbScan::realZbSha;
    static volatile BiConsumer<Class<?>, String> exposeFn = ZbScan::realExpose;
    static volatile Consumer<Class<?>> globalFn = ZbScan::realGlobal;
    static volatile BiFunction<String, ClassLoader, List<Class<?>>> original = ZbScan::realOriginal;
    static volatile Supplier<ClassLoader> hitLoader = ZbScan::realHitLoader;

    private static final ThreadLocal<Boolean> inner = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Entry> capture = new ThreadLocal<>();
    private static final java.util.concurrent.atomic.AtomicInteger hits = new java.util.concurrent.atomic.AtomicInteger(), misses = new java.util.concurrent.atomic.AtomicInteger();

    /** One log line at world entry: how many scans came from the cache. */
    public static void report() {
        if (hits.get() + misses.get() > 0) say(hits.get() + " scans from the cache, " + misses.get() + " scanned");
    }

    private static final ConcurrentHashMap<String, String> shaMemo = new ConcurrentHashMap<>();
    private static volatile String realZbShaMemo;

    static boolean inScan() { return inner.get(); }

    /** ZombieBuddy's own scan, with this site's hooks standing aside. */
    static List<Class<?>> scan(String pkg, ClassLoader loader) {
        inner.set(true);
        try { return original.apply(pkg, loader); }
        finally { inner.set(false); }
    }

    // ---- the sites ----

    /** Site PatchEngine.collectPatches: the list (hit or miss), or null so the original runs. */
    public static Object patches(String pkg, ClassLoader loader) {
        if (inner.get()) return null;
        String key;
        try {
            if (!guard.on || pkg == null || loader != null ) return null;   // only the classpath scan (null loader) is keyed
            key = keyOf(pkg);
            List<Class<?>> hit = tryHit(key, hitLoader.get());
            if (hit != null) { hits.incrementAndGet(); return chadFilter(hit); }
        } catch (Throwable t) { fail(t); return null; }
        misses.incrementAndGet();
        Entry cap = new Entry(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        List<Class<?>> res;
        inner.set(true);
        capture.set(cap);
        try { res = original.apply(pkg, loader); }   // the scan's own exceptions are ZombieBuddy's, unchanged
        finally { inner.set(false); capture.set(null); }
        try {
            List<String> names = new ArrayList<>();
            for (Class<?> c : res) names.add(c.getName());
            write(key, new Entry(names, cap.lua(), cap.globals(), packageClasses(pkg)));
        } catch (Throwable t) { fail(t); }
        return chadFilter(res);
    }

    /** chadCoord: holders that would make a Chad part stand aside, and luajitCoord H3: holders on a class pz-luajit swapped, are not handed to ZombieBuddy (the cache keeps the full list) */
    static List<Class<?>> chadFilter(List<Class<?>> in) {
        List<Class<?>> out = new ArrayList<>(in.size());
        for (Class<?> c : in) {
            String n = c.getName();
            if (ChadCoord.holderDropped(n.substring(n.lastIndexOf('.') + 1).replace('$', '.'))) continue;
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null && LuajitCoord.skips(p.className().replace('.', '/'))) continue;
            out.add(c);
        }
        return out;
    }

    /** Site Exposer.exposeClass(Class, String): records the call while a scan of ours runs. Never skips. */
    public static boolean onExpose(Class<?> c, String name) {
        try { Entry e = capture.get(); if (e != null) e.lua().add(new String[] {c.getName(), name}); } catch (Throwable ignored) {}
        return false;
    }

    /** Site Exposer.addClassWithGlobalLuaMethod(Class): records the call while a scan of ours runs. Never skips. */
    public static boolean onGlobal(Class<?> c) {
        try { Entry e = capture.get(); if (e != null) e.globals().add(c.getName()); } catch (Throwable ignored) {}
        return false;
    }

    // ---- hit ----

    /** The cached list with its effects replayed; null on a miss or when any class is gone (the entry is dropped). */
    private static List<Class<?>> tryHit(String key, ClassLoader loader) {
        Entry e = read(key);
        if (e == null) return null;
        List<Class<?>> patches = new ArrayList<>(), lua = new ArrayList<>(), globals = new ArrayList<>();
        try {   // load everything first: a failure leaves no effect behind
            for (String n : e.patches()) patches.add(Class.forName(n, false, loader));
            for (String[] l : e.lua()) lua.add(Class.forName(l[0], false, loader));
            for (String n : e.globals()) globals.add(Class.forName(n, false, loader));
        } catch (ClassNotFoundException | LinkageError x) {
            file(key).delete();
            return null;
        }
        for (int i = 0; i < lua.size(); i++) {
            try { exposeFn.accept(lua.get(i), e.lua().get(i)[1]); } catch (Throwable t) { say("exposeClass " + lua.get(i).getName() + ": " + t); }
        }
        for (Class<?> c : globals) {
            try { globalFn.accept(c); } catch (Throwable t) { say("addClassWithGlobalLuaMethod " + c.getName() + ": " + t); }
        }
        for (String n : e.all()) {   // stock's last loop loads every class of the package; a failure there is swallowed
            try { Class.forName(n, false, loader); } catch (Throwable ignored) { }
        }
        return patches;
    }

    /** Every failure is logged once with its cause (the guard only speaks at the 5th). */
    private static void fail(Throwable t) { say("failure: " + t); guard.fail(t); }

    private static void say(String s) { try { Log.say("zbScanCache: " + s); } catch (Throwable ignored) {} }

    // ---- key and store ----

    /** SHA-256 of ZombieBuddy's jar hash, the package, the kind and each classpath jar's hash in order. */
    static String keyOf(String pkg) throws Exception {
        StringBuilder sb = new StringBuilder(zbSha.get()).append('\n').append(pkg).append("\npatches");
        for (Path j : classpath.get()) sb.append('\n').append(jarSha(j));
        return hex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static String hex(byte[] b) { return HexFormat.of().formatHex(b); }

    /** The jar's hash, once per boot per (path, size, time). */
    private static String jarSha(Path p) throws IOException {
        String k = p + "|" + Files.size(p) + "|" + Files.getLastModifiedTime(p).toMillis();
        String v = shaMemo.get(k);
        if (v == null) { v = me.zed_0xff.zombie_buddy.Utils.sha256Hex(p); shaMemo.put(k, v); }
        return v;
    }

    private static File file(String key) { return Dirs.out("zbscan/" + key + ".txt"); }

    static void write(String key, Entry e) throws IOException {
        File f = file(key);
        f.getParentFile().mkdirs();
        StringBuilder sb = new StringBuilder("v2\n");
        for (String n : e.patches()) sb.append("P\t").append(n).append('\n');
        for (String[] l : e.lua()) sb.append("L\t").append(l[0]).append('\t').append(l[1]).append('\n');
        for (String n : e.globals()) sb.append("G\t").append(n).append('\n');
        for (String n : e.all()) sb.append("A\t").append(n).append('\n');
        Path tmp = Files.createTempFile(f.getParentFile().toPath(), "zbs", ".tmp");
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /** The stored entry, or null (missing, truncated or not ours). */
    static Entry read(String key) {
        try {
            File f = file(key);
            if (!f.isFile()) return null;
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals("v2")) return null;
            Entry e = new Entry(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            for (String l : lines.subList(1, lines.size())) {
                String[] p = l.split("\t", -1);
                switch (p[0]) {
                    case "P" -> e.patches().add(p[1]);
                    case "L" -> e.lua().add(new String[] {p[1], p[2]});
                    case "G" -> e.globals().add(p[1]);
                    case "A" -> e.all().add(p[1]);
                    default -> { return null; }
                }
            }
            return e;
        } catch (Throwable t) { return null; }
    }

    /** Every class directly in the package (not its sub-packages), from the classpath jars in order: what ClassGraph's getAllClasses gives collectPatches' last loop. */
    static List<String> packageClasses(String pkg) throws IOException {
        String dir = pkg.replace('.', '/') + "/";
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (Path j : classpath.get()) {
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(j.toFile())) {
                var en = z.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.startsWith(dir) && n.endsWith(".class") && n.indexOf('/', dir.length()) < 0) out.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            }
        }
        return new ArrayList<>(out);
    }

    // ---- the real ZombieBuddy ----

    /** The classpath collectPatches builds: ZombieBuddy's own jar, then every known mod jar not yet in it. */
    @SuppressWarnings("unchecked")
    static List<Path> realClasspath() {
        try {
            List<Path> cp = new ArrayList<>();
            cp.add(me.zed_0xff.zombie_buddy.Utils.getCurrentJarPath());
            Field f = me.zed_0xff.zombie_buddy.Loader.class.getDeclaredField("g_known_jars");
            f.setAccessible(true);
            Set<Path> known = (Set<Path>) f.get(null);
            if (known != null) for (Path p : known) if (!cp.contains(p)) cp.add(p);
            return cp;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** The loader ClassGraph's loadClass tries first with no override: the context loader, else the system one (ZB puts mod jars on it). */
    static ClassLoader realHitLoader() {
        ClassLoader c = Thread.currentThread().getContextClassLoader();
        return c != null ? c : ClassLoader.getSystemClassLoader();
    }

    static String realZbSha() {
        String v = realZbShaMemo;
        if (v == null) realZbShaMemo = v = me.zed_0xff.zombie_buddy.Utils.sha256Hex(me.zed_0xff.zombie_buddy.Utils.getCurrentJarPath());
        return v;
    }

    static void realExpose(Class<?> c, String name) { me.zed_0xff.zombie_buddy.Exposer.exposeClass(c, name); }

    static void realGlobal(Class<?> c) { me.zed_0xff.zombie_buddy.Exposer.addClassWithGlobalLuaMethod(c); }

    static List<Class<?>> realOriginal(String pkg, ClassLoader loader) { return me.zed_0xff.zombie_buddy.PatchEngine.collectPatches(pkg, loader); }
}

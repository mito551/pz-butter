package pzbutter;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * wovenJar (Plan 33 I3; off). One launch saves the final bytes of the game classes that ZombieBuddy and PZ Butter change into
 * woven.jar. Later launches have that jar first on the class path (JvmFlags writes the launcher, with the AOT cache) and load those
 * classes from it, so the cache can hold them. Nothing may weave them again: the saved patch classes are left out of ZombieBuddy's
 * list, and PZ Butter's own transformers run on the game's original bytes (so every feature still arms itself) with their output
 * thrown away. Nothing may redefine them either: the JVM never caches a redefined class.
 * A jar that must not be used (an input changed, the key is off, the last launch with it died before its first frame) gives a
 * normal start: a load hook ahead of ours hands every class in the jar the game's own bytes again, and the jar is deleted.
 * Not covered: with PZ Butter or ZombieBuddy removed nothing checks the jar, and its classes call code that is gone; deleting
 * woven.jar (the JVM skips a missing class path entry) or Steam's file check gives the stock start.
 */
@On(Threads.Kind.ANY)
public final class WovenJar {
    private WovenJar() {}

    enum Mode { OFF, DUMP, SERVE, FALLBACK }

    static volatile Mode mode = Mode.OFF;
    /** Serving: the internal names in the jar, and the patch classes that are already inside them. */
    static volatile Set<String> served = Set.of();
    static volatile Set<String> savedPatches = Set.of();
    /** Serving (C-292): saved classes whose mod jar changed; they start as without the jar and are saved again at the first frame. */
    static volatile Set<String> recapture = Set.of();
    private static volatile Path jar, list, serving, failed;
    /** Loaded before our preload: a fallback cannot reach these, so they are never saved. */
    private static volatile Set<String> early = Set.of();
    /** Serving: served classes that a patch outside the jar still has to be woven into. */
    private static final Set<String> rewoven = ConcurrentHashMap.newKeySet();
    /** Serving: true when FastTransform.applied was restored from woven.txt so wrap() can skip redoing FastTransform on originals. */
    static volatile boolean skipFastRedone;
    /** Serving: what running our transformers on the originals costs, which a finished version would not pay. Summed over threads. */
    static final java.util.concurrent.atomic.AtomicLong redone = new java.util.concurrent.atomic.AtomicLong(), redoNs = new java.util.concurrent.atomic.AtomicLong();
    /** Serving: the game's own bytes of a class, or null. */
    static volatile Function<String, byte[]> originals = name -> null;
    /** Dumping: classes a transformer of ours changed, and every patch class ZombieBuddy collected. */
    static final Set<String> changed = ConcurrentHashMap.newKeySet();
    private static final Set<Class<?>> collected = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    private static final List<Path> patchJars = java.util.Collections.synchronizedList(new ArrayList<>());

    static void reset() {
        mode = Mode.OFF;
        unverified = false;
        served = savedPatches = early = recapture = Set.of();
        rewoven.clear();
        originals = name -> null;
        changed.clear();
        collected.clear();
        patchJars.clear();
        redone.set(0);
        redoNs.set(0);
        skipFastRedone = false;
    }

    /** True when the class path's first entry is the saved jar. */
    static boolean servedBy(String classPath, String separator) {
        return isWovenName(firstName(classPath, separator));
    }

    private static String firstName(String classPath, String separator) {
        String first = classPath.split(java.util.regex.Pattern.quote(separator), 2)[0].replace('\\', '/');
        return first.substring(first.lastIndexOf('/') + 1);
    }

    /**
     * C-292: the saved jar takes two names in turn. A launch that saves a few classes again writes the other one, because the JVM keeps
     * the running jar open (Windows and Wine cannot replace an open file); the next launch deletes the pair it does not run from.
     */
    static boolean isWovenName(String fileName) { return fileName.equals("woven.jar") || fileName.equals("woven-2.jar"); }

    private static String otherName(String jarName) { return jarName.equals("woven.jar") ? "woven-2.jar" : "woven.jar"; }

    private static String listName(String jarName) { return jarName.replace(".jar", ".txt"); }

    private static boolean fromWoven(java.security.CodeSource from) {
        if (from == null || from.getLocation() == null) return false;
        String p = from.getLocation().getPath();
        return isWovenName(p.substring(p.lastIndexOf('/') + 1));
    }

    /** Premain, before the game's classes load. */
    static void preInit() {
        try {
            var inst = ZbAccess.instrumentation();
            var loaded = new java.util.HashSet<String>();
            if (inst != null) for (Class<?> c : inst.getAllLoadedClasses()) loaded.add(c.getName().replace('.', '/'));
            start(Dirs.out("woven").toPath(), System.getProperty("java.class.path", ""), java.io.File.pathSeparator,
                Settings.enabled && Settings.flag("wovenJar"), loaded, t -> inst.addTransformer(t, false));
            WovenResources.install(inst, System.getProperty("java.class.path", ""), java.io.File.pathSeparator);   // a class file read as a resource is the jar's own, not the woven one
        } catch (Throwable t) {
            Log.say("wovenJar off: " + t);
        } finally {
            if (mode != Mode.DUMP) Settings.track(false);   // only a launch that saves needs the keys read
        }
    }

    /**
     * Decides this launch. loaded: internal names already loaded. install: adds a load hook that retransforms do not re-run; it
     * must be in place before any hook of ours.
     */
    static void start(Path dir, String classPath, String separator, boolean asked, Set<String> loaded, java.util.function.Consumer<ClassFileTransformer> install) {
        boolean onWoven = servedBy(classPath, separator);
        paths(dir, onWoven ? firstName(classPath, separator) : "woven.jar");
        early = loaded;
        boolean onPath = onWoven && Files.isRegularFile(jar);   // the JVM skips a missing entry
        try {
            boolean died = Files.exists(serving);
            if (died) {
                // ponytail: a launch the player closes before the first frame counts too; saving again waits for a changed input
                if (Files.isRegularFile(list)) Files.copy(list, failed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.delete(serving);
            }
            if (onPath) {
                String other = otherName(jar.getFileName().toString());
                for (Path p : new Path[] {jar.resolveSibling(listName(other)), jar.resolveSibling(other)}) Files.deleteIfExists(p);   // the JVM runs from this pair
                Manifest m = null;
                Set<String> stale = Set.of();
                String why = !asked ? "the key is off" : died ? "the last launch with it did not reach its first frame" : null;
                if (why == null) {
                    try { m = read(list); why = stale(m); }
                    catch (Exception x) { why = "its list cannot be read"; }
                }
                if (why == null) {
                    stale = staleClasses(m);
                    // ponytail: past half, saving them again costs as much as a normal start; a finer bar wants timings
                    if (stale.size() * 2 > m.classes().size()) why = stale.size() + " of its " + m.classes().size() + " classes changed with their mods";
                }
                if (why != null) {
                    fallback(why, classPath, separator, install);
                    return;
                }
                originals = originalsFrom(withJars(classPath, separator, m.modJars().keySet()), separator);
                var keep = new java.util.HashSet<>(m.classes());
                keep.removeAll(stale);
                served = keep;
                var patches = new java.util.HashSet<String>();
                for (String p : m.patches()) { String t = m.targets().get(p); if (t == null || !stale.contains(t)) patches.add(p); }
                savedPatches = patches;
                recapture = stale;
                if (!stale.isEmpty()) handBack(stale, originals, install);
                skipFastRedone = !m.applied().isEmpty() && Settings.flag("wovenSkipRedone");
                if (skipFastRedone) for (String id : m.applied()) if (!stale.contains(clsOf(id))) FastTransform.applied.add(id);   // the stale classes run FastTransform for real (not served)
                Files.writeString(serving, "");
                mode = Mode.SERVE;
                Log.say("wovenJar: serving " + served.size() + " classes, leaving out " + savedPatches.size() + " patch classes"
                    + (stale.isEmpty() ? "" : "; " + stale.size() + " start normally (their mod changed) and are saved again at the first frame")
                    + (skipFastRedone ? " (skipping FastTransform redo for " + m.applied().size() + " applied rewrites)" : ""));
                return;
            }
            boolean broken = stillMatches(failed), good = !broken && usableJar(dir) != null;
            if (!good) discard();   // off the class path now, so it can go
            if (good && asked) Log.say("wovenJar: a saved jar is ready and is used once the launcher puts it on the class path (jvmJson writes that at the first frame); this launch starts normally");
            if (!asked || good) return;   // a good jar waits for the launcher edit to put it on the class path
            if (broken) { Log.say("wovenJar: off until a game or mod file or a setting changes (the last jar did not reach a first frame)"); return; }
            Files.deleteIfExists(failed);
            mode = Mode.DUMP;
            Log.say("wovenJar: this launch saves the woven classes at the first frame");
        } catch (Throwable t) {
            if (onPath && mode != Mode.FALLBACK) fallback("it cannot be checked: " + t, classPath, separator, install);
            else Log.say("wovenJar off: " + t);
        }
    }

    private static void paths(Path dir, String jarName) {
        jar = dir.resolve(jarName);
        list = dir.resolve(listName(jarName));
        serving = dir.resolve("serving");
        failed = dir.resolve("failed");
    }

    private static boolean stillMatches(Path listFile) {
        try { return Files.isRegularFile(listFile) && stale(read(listFile)) == null; }
        catch (Exception x) { return false; }
    }

    /**
     * The luaJit runtime classes of this PZ Butter jar, to be saved in the woven jar so the AOT cache can hold them (C-172 Task 6):
     * LuaJit, LuaJitCompiled, LuaJitOps, LuaJitCache and their nested classes. LuaJitCompiler (Class-File API, cache misses only) and
     * LuaJitRewrite stay out.
     */
    static Map<String, byte[]> jitRuntime(Path ownJar) throws IOException {
        var out = new java.util.TreeMap<String, byte[]>();
        try (var j = new JarFile(ownJar.toFile(), false)) {
            for (var en = j.entries(); en.hasMoreElements(); ) {
                JarEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".class") || !n.startsWith("pzbutter/LuaJit")) continue;
                String base = n.substring(0, n.length() - 6), top = base.contains("$") ? base.substring(0, base.indexOf('$')) : base;
                if (!java.util.Set.of("pzbutter/LuaJit", "pzbutter/LuaJitCompiled", "pzbutter/LuaJitOps", "pzbutter/LuaJitCache").contains(top)) continue;
                try (var in = j.getInputStream(e)) { out.put(base, in.readAllBytes()); }
            }
        }
        return out;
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
            var need = read(j.resolveSibling(listName(j.getFileName().toString()))).modJars().keySet();
            if (need.isEmpty()) return j;
            var have = new LinkedHashSet<>(ModJars.forLauncher(dir));
            for (Path p : need)
                if (!have.contains(p)) { Log.say("wovenJar: not used, its classes need " + p.getFileName() + ", which the launcher leaves out"); return null; }
            return j;
        } catch (Throwable t) { return null; }
    }

    /** Only for a jar that is not on this JVM's class path: the JVM opens it again by name ("error in finding JAR file"). */
    private static void discard() {
        for (Path p : new Path[] {list, jar, jar.resolveSibling("woven-2.txt"), jar.resolveSibling("woven-2.jar"), jar.resolveSibling(LuaJitCache.LIST), jar.resolveSibling(LuaJitCache.JAR), jar.resolveSibling(LuaJitCache.JAR2)}) {   // a compiled-Lua cache from before C-261 lived here
            try { Files.deleteIfExists(p); }
            catch (IOException io) { Log.say("wovenJar: " + p.getFileName() + " stays for now: " + io); }
        }
    }

    /** The jar is already on the class path: every class in it gets the game's bytes again, so this launch weaves as without it. */
    private static void fallback(String why, String classPath, String separator, java.util.function.Consumer<ClassFileTransformer> install) {
        mode = Mode.FALLBACK;
        var inJar = new java.util.HashSet<String>();
        try (var j = new JarFile(jar.toFile(), false)) {   // its own entries, not the list, which may be the broken part
            j.stream().map(JarEntry::getName).filter(n -> n.endsWith(".class")).forEach(n -> inJar.add(n.substring(0, n.length() - 6)));
        } catch (Exception x) {
            Log.say("wovenJar: woven.jar cannot be opened: " + x);
        }
        // dumping leaves these out; one here means the load order moved, and no load hook reaches it
        for (String n : early) if (inJar.contains(n)) Log.say("wovenJar: " + n + " was already loaded from the jar and keeps that copy this launch");
        // mod classes are in woven.jar too: their originals are in the mod jars as they are now
        String paths = classPath;
        try { var m = read(list); var jars = new LinkedHashSet<>(m.inputs().keySet()); jars.addAll(m.modJars().keySet()); paths = withJars(classPath, separator, jars); }
        catch (Exception x) { Log.say("wovenJar: no list, mod classes keep the saved copy: " + x); }   // ponytail: a broken list only
        fallbackNames = inJar;
        handBack(inJar, originalsFrom(paths, separator), install);
        LuaJitCache.discard(jar.getParent());
        try { Files.deleteIfExists(list); }   // never used again; the jar goes once a launch no longer names it
        catch (IOException io) { Log.say("wovenJar: " + io); }
        Log.say("wovenJar: not used, " + why + ". Normal start: " + inJar.size() + " classes get the game's bytes again");
    }

    /** Every class of these as it loads gets the bytes of the jars it came from, not the saved jar's. */
    /** C-348 diagnosis: the classes the hand-back hook replaced, and those the saved jar holds (fallback launches). */
    private static final Set<String> handed = ConcurrentHashMap.newKeySet();
    private static volatile Set<String> fallbackNames = Set.of();

    private static void handBack(Set<String> names, Function<String, byte[]> game, java.util.function.Consumer<ClassFileTransformer> install) {
        install.accept(new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
                if (redefining != null || name == null || name.startsWith("pzbutter/") || l != ClassLoader.getSystemClassLoader() || !names.contains(name)) return null;   // our own classes have no original
                byte[] original = game.apply(name);
                if (original == null) Log.say("wovenJar: no original of " + name);
                else handed.add(name);
                return original;
            }
        });
    }

    /** The class path with these jars after it. */
    private static String withJars(String classPath, String separator, java.util.Collection<Path> jars) {
        var paths = new StringBuilder(classPath);
        for (Path p : jars) if (p.toString().endsWith(".jar")) paths.append(separator).append(p);
        return paths.toString();
    }

    /** A class's bytes from the class path's jars other than the saved one, or null. */
    private static Function<String, byte[]> originalsFrom(String classPath, String separator) {
        var jars = new ArrayList<JarFile>();
        for (String entry : classPath.split(java.util.regex.Pattern.quote(separator))) {
            if (!entry.endsWith(".jar") || isWovenName(Path.of(entry).getFileName().toString())) continue;
            try { jars.add(new JarFile(Path.of(entry).toFile(), false)); }
            catch (Exception x) { Log.say("wovenJar: " + entry + ": " + x); }
        }
        return name -> {
            for (JarFile j : jars) {
                JarEntry e = j.getJarEntry(name + ".class");
                if (e == null) continue;
                try (var in = j.getInputStream(e)) { return in.readAllBytes(); }
                catch (IOException io) { return null; }
            }
            return null;
        };
    }

    // ---- hooks ----

    static ClassFileTransformer wrap(ClassFileTransformer inner) { return wrap(inner, name -> true); }

    /**
     * Around every transformer of ours that weaves game classes. armsOn: the served classes it still has to run on, for what that
     * run switches on. Everything else it would make for them is thrown away, so it is not made: 2026-11-28 on the trial's 168
     * classes, offline, the worker rewrite alone was 176 ms cold and has no side effect.
     */
    static ClassFileTransformer wrap(ClassFileTransformer inner, java.util.function.Predicate<String> armsOn) {
        return new ClassFileTransformer() {
            @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes)
                    throws java.lang.instrument.IllegalClassFormatException {
                if (mode == Mode.SERVE && name != null && served.contains(name)) {
                    if (skipFastRedone && inner instanceof FastTransform) return null;
                    if (!armsOn.test(name)) return null;
                    long t0 = System.nanoTime();
                    byte[] original = originals.apply(name);
                    // run for what it records and arms; the class already holds the result
                    if (original != null) {
                        inner.transform(module, loader, name, redefining, pd, original);
                        redone.incrementAndGet();
                        redoNs.addAndGet(System.nanoTime() - t0);
                    }
                    return null;
                }
                byte[] out = inner.transform(module, loader, name, redefining, pd, bytes);
                // C-143: FastTransform checks each rewrite itself; the other transformers' output gets the same bytecode check (a bad class stays stock)
                if (verifyOthers && out != null && name != null && !(inner instanceof FastTransform)) {
                    final byte[] made = out;
                    String bad = checked(name, () -> FastTransform.verifyError(made, loader));
                    if (bad != null) { Log.say("wovenJar: " + inner.getClass().getSimpleName() + " " + name + " does not verify, left stock: " + bad); return null; }
                }
                if (out != null && mode == Mode.DUMP && name != null) changed.add(name);
                return out;
            }
        };
    }

    /** Test seam: the bytecode check of the non-FastTransform transformers' output (tests feed fake bytes). */
    static volatile boolean verifyOthers = true;

    /** A rewrite of this launch failed the bytecode check while saving. */
    static volatile boolean unverified;

    /**
     * The bytecode check of a rewrite: its error, or null. Not run on bytes that serving throws away (49-75 ms with the default
     * keys, offline); so a launch where one fails while saving writes no jar, or serving would report that feature as on.
     */
    static String checked(String internalName, java.util.function.Supplier<String> verify) {
        if (mode == Mode.SERVE && served.contains(internalName)) return null;
        String error = verify.get();
        if (error != null && (mode == Mode.DUMP || recapture.contains(internalName))) unverified = true;
        return error;
    }

    /** Site PatchEngine.collectPatches: the list below, its patch classes prepared in one step with zbPatchBatch (C-294). */
    @SuppressWarnings("unchecked")
    public static Object patches(String pkg, ClassLoader loader) {
        Object r = patchList(pkg, loader);
        if (ZbScan.inScan() || !pzbutter.PatchBatch.on()) return r;
        if (r == null) r = ZbScan.scan(pkg, loader);   // the scan's own exceptions are ZombieBuddy's, unchanged
        pzbutter.PatchBatch.prepare((List<Class<?>>) r);
        return r;
    }

    /** With the trial off this is the scan cache's hook, as before. */
    static Object patchList(String pkg, ClassLoader loader) {
        if (mode == Mode.OFF || mode == Mode.FALLBACK) return ZbScan.patches(pkg, loader);
        if (ZbScan.inScan()) return null;
        List<Class<?>> all = ZbScan.scan(pkg, loader);   // the scan's own exceptions are ZombieBuddy's, unchanged
        try {
            if (mode == Mode.DUMP) {
                collected.addAll(all);
                for (Class<?> c : all) {
                    var from = c.getProtectionDomain().getCodeSource();
                    if (from != null && from.getLocation() != null) {
                        Path p = Path.of(from.getLocation().toURI());
                        if (!patchJars.contains(p)) patchJars.add(p);
                    }
                }
                return all;
            }
            List<Class<?>> left = without(all, savedPatches);
            if (!recapture.isEmpty()) collected.addAll(left);   // the patch classes of the classes saved again
            rewovenBy(left);
            Log.say("wovenJar: " + pkg + ": " + (all.size() - left.size()) + " of " + all.size() + " patch classes are in the jar");
            return left;
        } catch (Throwable t) {
            Log.say("wovenJar: " + pkg + ": " + t);
            if (mode != Mode.SERVE) return all;
            try { Files.copy(list, failed, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException io) { Log.say("wovenJar: " + io); }
            return List.of();   // weaving twice is not an option; the next launch starts normally
        }
    }

    static List<Class<?>> without(List<Class<?>> all, Set<String> saved) {
        var left = new ArrayList<Class<?>>(all.size());
        for (Class<?> c : all) if (!saved.contains(c.getName())) left.add(c);
        return left;
    }

    // ---- no redefinition of a served class ----

    static void rewovenBy(List<Class<?>> patchClasses) {
        for (Class<?> c : patchClasses) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null) rewoven.add(p.className().replace('.', '/'));
        }
    }

    /** True when PZ Butter must not retransform this class: the jar's copy is final, and a redefined class never enters the AOT cache. */
    static boolean keep(String internalName) {
        return mode == Mode.SERVE && served.contains(internalName) && !rewoven.contains(internalName);
    }

    /** For a kept class that was loaded before a rewrite of ours was installed: runs it on the original so it arms. */
    static void arm(ClassFileTransformer wrapped, String internalName) {
        try { wrapped.transform(null, ClassLoader.getSystemClassLoader(), internalName, null, null, new byte[0]); }
        catch (Throwable t) { Log.say("wovenJar: " + internalName + ": " + t); }
    }

    // ---- what to save ----

    record Plan(Set<String> classes, Set<String> patches) {}

    /**
     * The classes to save and the patch classes then to leave out: what our transformers changed plus every patched class, without
     * ZombieBuddy's, the JDK's and our own, without a class loaded before our preload, and without a class that has a delegating (non-advice) patch, whose set-up a jar cannot
     * carry. A patch class is left out only when its target is saved.
     */
    static Plan plan(List<Class<?>> patchClasses, Set<String> changedByUs, Set<String> loadedEarly) {
        var classes = new LinkedHashSet<>(changedByUs);
        var delegated = new java.util.HashSet<String>();
        var targetOf = new HashMap<String, String>();
        for (Class<?> c : patchClasses) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null) continue;
            String target = p.className().replace('.', '/');
            classes.add(target);
            targetOf.put(c.getName(), target);
            if (!p.isAdvice()) delegated.add(target);
        }
        boolean luajit = LuajitCoord.guarded();   // H2: pz-luajit swaps these at load and aborts on changed stock bytes
        classes.removeIf(n -> delegated.contains(n) || loadedEarly.contains(n) || n.startsWith("me/zed_0xff/") || n.startsWith("java/") || n.startsWith("jdk/") || n.startsWith("pzbutter/")
            || luajit && LuajitCoord.SHADOWED.contains(n));
        var patches = new LinkedHashSet<String>();
        targetOf.forEach((patch, target) -> { if (classes.contains(target)) patches.add(patch); });
        return new Plan(classes, patches);
    }

    /** How many calls into PZ Butter or a patch class the class makes: a hook woven in twice shows as twice the calls. */
    static int hookCalls(byte[] classFile, Set<String> patchOwners) {
        int n = 0;
        for (var m : ClassFile.of().parse(classFile).methods())
            if (m.code().isPresent())
                for (var e : m.code().get().elementList())
                    if (e instanceof InvokeInstruction i && (i.owner().asInternalName().startsWith("pzbutter/") || patchOwners.contains(i.owner().asInternalName()))) n++;
        return n;
    }

    // ---- the jar and its list ----

    /**
     * inputs: what every class depends on (a change sends them all back). modJars and deps (C-292): the mod jars by hash, and for each
     * class the ones it depends on (its own jar, and the jar of every patch class aimed at it). targets: patch class to its target.
     */
    record Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game,
        Map<Path, String> mods, String runtime, Map<String, String> keys, Map<Path, String> modJars, Map<String, Set<Path>> deps, Map<String, String> targets,
        Set<String> applied) {
        Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game, Map<Path, String> mods, String runtime, Map<String, String> keys) {
            this(classes, patches, inputs, settings, game, mods, runtime, keys, Map.of(), Map.of(), Map.of(), Set.of());
        }
        Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game, Map<Path, String> mods, String runtime) {
            this(classes, patches, inputs, settings, game, mods, runtime, Map.of());
        }
    }

    /** H2: a jar made with pz-luajit (shadowed classes left out) is not reused without it, nor the other way round. */
    private static String runtime() { return Runtime.version() + " cpus=" + Runtime.getRuntime().availableProcessors() + (LuajitCoord.guarded() ? " pz-luajit" : ""); }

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

    /** patches: each patch class with its target (null: not known). deps: per class, the mod jars it depends on (C-292). */
    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, Map<String, String> patches, List<Path> inputs, Path settings,
            Path game, Path zbConfig, Map<String, String> keys, Map<String, Set<Path>> deps, Set<String> applied) throws Exception {
        Files.createDirectories(jarFile.getParent());
        Files.deleteIfExists(listFile);   // no list, no use: written last
        Path part = jarFile.resolveSibling(jarFile.getFileName() + ".part");
        try (var out = new JarOutputStream(Files.newOutputStream(part))) {
            for (var e : new TreeMap<>(classes).entrySet()) {
                out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        Files.move(part, jarFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var lines = new ArrayList<String>();
        lines.add("game\t" + game);
        lines.add("runtime\t" + runtime());
        for (Path p : inputs) lines.add("input\t" + hash(p) + "\t" + p);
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

    static Manifest read(Path listFile) throws IOException {
        var classes = new java.util.HashSet<String>();
        var patches = new java.util.HashSet<String>();
        var applied = new java.util.HashSet<String>();
        var inputs = new java.util.LinkedHashMap<Path, String>();
        var settings = new java.util.LinkedHashMap<Path, String>();
        var mods = new java.util.LinkedHashMap<Path, String>();
        var keys = new java.util.TreeMap<String, String>();
        var modJars = new java.util.LinkedHashMap<Path, String>();
        var byIndex = new HashMap<String, Path>();
        var deps = new HashMap<String, Set<Path>>();
        var targets = new HashMap<String, String>();
        Path game = null;
        String runtime = null;
        for (String line : Files.readAllLines(listFile, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t");
            switch (f[0]) {
                case "game" -> game = Path.of(f[1]);
                case "runtime" -> runtime = f[1];
                case "input" -> inputs.put(Path.of(f[2]), f[1]);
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
        return new Manifest(classes, patches, inputs, settings, game, mods, runtime, keys, modJars, deps, targets, applied);
    }

    /** The keys the coordinators (Lugli, Chad) may switch off at main, after this premain check. */
    private static Set<String> coordinatedLater() {
        return Settings.coordinatedKeys();
    }

    /** Why the jar no longer matches what it was made from, or null. */
    static String stale(Manifest m) {
        if (!m.runtime().equals(runtime())) return "Java or the core count changed";
        String why = changed(m.inputs(), WovenJar::hash, null);
        if (why == null) why = changed(m.settings(), WovenJar::settingsHash, "the settings changed");
        if (why == null) {
            var later = coordinatedLater();
            for (var e : m.keys().entrySet()) {
                // R-310b (2026-12-17): LugliCoord.main and ChadCoord force their keys off after premain, so the dump at the first frame
                // saved "false" where this premain check still reads "true" (findItemOnce); both sides reach the same answer by the first frame
                if (e.getValue().equals("false") && later.contains(e.getKey())) continue;
                if (!e.getValue().equals(String.valueOf(Settings.effective(e.getKey()))) && !e.getValue().equals(String.valueOf(Settings.effectiveUnforced(e.getKey())))) { why = "setting " + e.getKey() + " changed"; break; }
            }
        }
        if (why == null) why = changed(m.mods(), WovenJar::modsHash, "ZombieBuddy's preload mods changed");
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
            zip.stream().forEach(e -> sha.update((e.getName() + "|" + e.getSize() + "|" + e.getCrc() + "\n").getBytes(StandardCharsets.UTF_8)));
        } catch (java.util.zip.ZipException notAJar) {
            try (var in = Files.newInputStream(p)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    // ---- the first frame ----

    static void reachedFirstFrame() {
        try { if (serving != null) Files.deleteIfExists(serving); }
        catch (IOException io) { Log.say("wovenJar: " + io); }
    }

    /** The loaded classes that came from the saved jar. */
    private static Set<String> fromJar(Instrumentation inst) {
        var names = new LinkedHashSet<String>();
        for (Class<?> c : inst.getAllLoadedClasses()) {
            String n = c.getName().replace('.', '/');
            if (served.contains(n) && fromWoven(c.getProtectionDomain().getCodeSource())) names.add(n);
        }
        return names;
    }

    /** C-348: which classes of the discarded jar are loaded from it without having been handed back. One line, first 12 named. */
    private static void diagnoseFallback() {
        try {
            Instrumentation inst = ZbAccess.instrumentation();
            var miss = new ArrayList<String>();
            var loaders = new TreeMap<String, Integer>();
            int fromJarN = 0;
            for (Class<?> c : inst.getAllLoadedClasses()) {
                String n = c.getName().replace('.', '/');
                if (!fallbackNames.contains(n) || !fromWoven(c.getProtectionDomain().getCodeSource())) continue;
                fromJarN++;
                if (!handed.contains(n) && !n.startsWith("pzbutter/")) { miss.add(n); loaders.merge(c.getClassLoader() == null ? "boot" : c.getClassLoader().getClass().getName(), 1, Integer::sum); }
            }
            Log.say("wovenJar: discard launch, " + handed.size() + " classes handed back, " + fromJarN + " loaded from the jar, " + miss.size() + " of them never handed back"
                + (miss.isEmpty() ? "" : " by loader " + loaders + ": " + String.join(", ", miss.subList(0, Math.min(12, miss.size())))));
            if (miss.size() > 12) Log.say("wovenJar: discard launch, the other never handed back: " + String.join(", ", miss.subList(12, miss.size())));
        } catch (Throwable t) { Log.say("wovenJar: diagnosis " + t); }
    }

    /** Main thread, once every mod's patches are in: saves the classes, or reports the served ones. */
    static void atFirstFrame() {
        if (mode == Mode.FALLBACK) { diagnoseFallback(); return; }
        if (mode != Mode.DUMP && mode != Mode.SERVE) return;
        try {
            Instrumentation inst = ZbAccess.instrumentation();
            boolean modsChanged = jar != null && (Settings.flag("wovenJarMods") || needsModJars(jar)) && ModJars.record(jar.getParent());   // Plan 38c M2
            if (mode == Mode.DUMP) {
                dump(inst);
                JvmJson.init();   // the launcher edit again: it can now put the jar on the class path
            } else {
                if (!recapture.isEmpty()) resave(inst);
                if (modsChanged || !recapture.isEmpty()) JvmJson.init();   // a new mod jar list or a new saved jar for the next launch
                reachedFirstFrame();
                if (Settings.flag("devWovenCheck")) verify(inst);   // redefines every served class: never in a launch that records
                else Log.say("wovenJar: " + fromJar(inst).size() + " classes loaded from the jar (" + served.size() + " in it)");
            }
        } catch (Throwable t) {
            Log.say("wovenJar: " + t);
        }
    }

    /**
     * The final bytes of these classes: a transformer registered now runs after every weaver installed so far, and a retransform
     * takes each class through the whole chain again.
     */
    static Map<String, byte[]> capture(Instrumentation inst, Set<String> names) throws Exception {
        var got = new ConcurrentHashMap<String, byte[]>();
        ClassFileTransformer last = new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
                if (name != null && redefining != null && names.contains(name)) got.put(name, bytes.clone());
                return null;
            }
        };
        var batch = new ArrayList<Class<?>>();
        var missing = new ArrayList<String>();
        for (String n : names) {
            try {
                Class<?> c = Class.forName(n.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
                if (inst.isModifiableClass(c)) batch.add(c);
            } catch (Throwable t) {
                missing.add(n);
            }
        }
        if (!missing.isEmpty())   // C-309: one line, not one per class (mod classes the system loader cannot see)
            Log.say("wovenJar: " + missing.size() + " classes not saved, the system class loader cannot load them: " + String.join(", ", missing.subList(0, Math.min(5, missing.size()))) + (missing.size() > 5 ? ", ..." : ""));
        inst.addTransformer(last, true);
        try {
            try { inst.retransformClasses(batch.toArray(Class<?>[]::new)); }   // C-294: one JVM call (each walks every loaded class)
            catch (Throwable all) {
                got.clear();   // nothing of a refused batch is kept: one by one, as before
                for (Class<?> c : batch) {
                    try { inst.retransformClasses(c); }
                    catch (Throwable t) { got.remove(c.getName().replace('.', '/')); Log.say("wovenJar: " + c.getName() + " not saved: " + t); }
                }
            }
        } finally { inst.removeTransformer(last); }
        return got;
    }

    private static void dump(Instrumentation inst) throws Exception {
        if (unverified) { Log.say("wovenJar: nothing saved, a rewrite failed the bytecode check (see above)"); return; }
        long t0 = System.nanoTime();
        List<Class<?>> all;
        synchronized (collected) { all = new ArrayList<>(collected); }
        Plan plan = plan(all, changed, early);
        Map<String, byte[]> got = capture(inst, plan.classes());
        if (Settings.flag("luaJit")) {
            try { got.putAll(jitRuntime(Path.of(WovenJar.class.getProtectionDomain().getCodeSource().getLocation().toURI()))); }
            catch (Throwable t) { Log.say("wovenJar: the luaJit classes are not saved: " + t); }
        }
        Set<String> kept = plan(all, changed, early).patches();
        var patches = new java.util.LinkedHashMap<String, String>();
        for (Class<?> c : all) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            String target = p == null ? null : p.className().replace('.', '/');
            if (p != null && kept.contains(c.getName()) && got.containsKey(target)) patches.put(c.getName(), target);
        }
        Path game = null;
        var inputs = new LinkedHashSet<Path>();
        synchronized (patchJars) { inputs.addAll(patchJars); }
        for (String n : got.keySet()) {   // every jar a saved class came from, so a mod update makes the woven jar stale
            try {
                var src = Class.forName(n.replace('/', '.'), false, ClassLoader.getSystemClassLoader()).getProtectionDomain().getCodeSource();
                if (src != null) inputs.add(Path.of(src.getLocation().toURI()).toAbsolutePath());
            } catch (Throwable ignored) { }   // jitRuntime classes: from our own jar, added below
        }
        for (String entry : System.getProperty("java.class.path", "").split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)))
            if (entry.endsWith(".jar")) {
                Path p = Path.of(entry).toAbsolutePath();
                inputs.add(p);
                if (p.getFileName().toString().contains("projectzomboid") || p.getFileName().toString().equals("game-unsigned.jar")) game = p;
            }
        var from = ClassLoader.getSystemClassLoader().loadClass("zombie.GameWindow").getProtectionDomain().getCodeSource();
        if (from != null) game = Path.of(from.getLocation().toURI());
        if (game == null) throw new IllegalStateException("the game's jar is not known");
        inputs.add(game);
        inputs.add(Path.of(WovenJar.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        if (ZbAccess.class.getClassLoader() != null) {
            var zb = me.zed_0xff.zombie_buddy.Patch.class.getProtectionDomain().getCodeSource();
            if (zb != null) inputs.add(Path.of(zb.getLocation().toURI()));
        }
        // the installed game jar too: in a launch from its unsigned copy, an update changes only this one
        for (Path p : new Path[] {Path.of(System.getProperty("user.dir", "."), "projectzomboid.jar").toAbsolutePath(), Dirs.zomboid().toPath().resolve("mods/default.txt")})
            if (Files.isRegularFile(p)) inputs.add(p);
        Path zbConfig = Path.of(System.getProperty("user.home", "."), ".zombie_buddy", "config.json");
        var deps = modDeps(got.keySet(), all, java.util.Set.copyOf(inputs));
        for (var d : deps.values()) inputs.removeAll(d);   // a mod jar sends back only its own classes (C-292)
        var global = globalJars();
        synchronized (patchJars) { for (Path p : patchJars) if (!global.contains(p.toAbsolutePath())) inputs.remove(p); }   // patches on unsaved classes weave at every start anyway
        write(jar, list, got, patches, new ArrayList<>(inputs), Settings.file() == null ? null : Settings.file().toPath(), game,
            Files.isRegularFile(zbConfig) ? zbConfig : null, Settings.readValues(), deps, FastTransform.applied);
        Settings.track(false);
        Log.say("wovenJar: saved " + got.size() + " of " + plan.classes().size() + " classes and " + patches.size() + " patch classes to " + jar
            + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    /**
     * C-292: per saved class, the mod jars its bytes depend on: the jar it came from and the jar of every patch class aimed at it, among
     * jars: the patch jars and the saved classes' jars this launch found. The game, our jar, ZombieBuddy's and the other class path jars
     * stay global, as before.
     */
    static Map<String, Set<Path>> modDeps(Set<String> saved, List<Class<?>> patchClasses, Set<Path> jars) {
        var global = globalJars();
        var out = new HashMap<String, Set<Path>>();
        java.util.function.BiConsumer<String, Class<?>> add = (name, c) -> {
            try {
                var src = c.getProtectionDomain().getCodeSource();
                if (src == null || src.getLocation() == null) return;
                Path p = Path.of(src.getLocation().toURI()).toAbsolutePath();
                if (jars.contains(p) && !global.contains(p) && p.toString().endsWith(".jar")) out.computeIfAbsent(name, k -> new java.util.HashSet<>()).add(p);
            } catch (Throwable ignored) { }
        };
        for (String n : saved) {
            try { add.accept(n, Class.forName(n.replace('/', '.'), false, ClassLoader.getSystemClassLoader())); }
            catch (Throwable ignored) { }   // jitRuntime classes: our own jar
        }
        for (Class<?> c : patchClasses) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null && saved.contains(p.className().replace('.', '/'))) add.accept(p.className().replace('.', '/'), c);
        }
        return out;
    }

    /** The class path's jars, ours and ZombieBuddy's: a change to any of them sends back every class. */
    private static Set<Path> globalJars() {
        var global = new java.util.HashSet<Path>();
        for (String entry : System.getProperty("java.class.path", "").split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)))
            if (entry.endsWith(".jar")) global.add(Path.of(entry).toAbsolutePath());
        try { global.add(Path.of(WovenJar.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath()); } catch (Throwable ignored) { }
        try { global.add(Path.of(me.zed_0xff.zombie_buddy.Patch.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath()); } catch (Throwable ignored) { }
        return global;
    }

    /** Serving with stale classes: their final bytes now, saved with the served ones under the other name. */
    private static void resave(Instrumentation inst) throws Exception {
        if (unverified) { Log.say("wovenJar: nothing saved again, a rewrite failed the bytecode check (see above)"); return; }
        long t0 = System.nanoTime();
        List<Class<?>> all;
        synchronized (collected) { all = new ArrayList<>(collected); }
        Map<String, byte[]> got = capture(inst, recapture);
        var targets = new java.util.LinkedHashMap<String, String>();
        var jars = new java.util.HashSet<Path>();
        for (Class<?> c : all) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null || !got.containsKey(p.className().replace('.', '/'))) continue;
            if (p.isAdvice()) targets.put(c.getName(), p.className().replace('.', '/'));
            else got.remove(p.className().replace('.', '/'));   // a delegating patch now: the jar cannot carry its set-up
            try { jars.add(Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath()); } catch (Throwable ignored) { }
        }
        targets.values().removeIf(t -> !got.containsKey(t));
        for (String n : got.keySet()) {
            try { jars.add(Path.of(Class.forName(n.replace('/', '.'), false, ClassLoader.getSystemClassLoader()).getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath()); }
            catch (Throwable ignored) { }
        }
        Path next = writeNext(got, modDeps(got.keySet(), all, jars), targets);
        Log.say("wovenJar: saved " + got.size() + " of " + recapture.size() + " changed classes again, with the " + served.size() + " served ones, to " + next
            + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    /**
     * The served classes from the running jar plus these, under the other name, with the running list's global inputs. The running
     * list goes: this pair is used up. A recaptured class that was not captured is left out, so it starts normally next time.
     */
    static Path writeNext(Map<String, byte[]> captured, Map<String, Set<Path>> capturedDeps, Map<String, String> capturedTargets) throws Exception {
        Manifest m = read(list);
        var classes = new HashMap<String, byte[]>();
        try (var j = new JarFile(jar.toFile(), false)) {
            for (String n : served) {
                JarEntry e = j.getJarEntry(n + ".class");
                if (e != null) try (var in = j.getInputStream(e)) { classes.put(n, in.readAllBytes()); }
            }
        }
        classes.putAll(captured);
        var deps = new HashMap<String, Set<Path>>();
        for (String n : served) if (m.deps().containsKey(n)) deps.put(n, m.deps().get(n));
        deps.putAll(capturedDeps);
        var targets = new java.util.LinkedHashMap<String, String>();
        for (String p : savedPatches) targets.put(p, m.targets().get(p));
        targets.putAll(capturedTargets);
        String name = otherName(jar.getFileName().toString());
        Path nextJar = jar.resolveSibling(name);
        write(nextJar, jar.resolveSibling(listName(name)), classes, targets, new ArrayList<>(m.inputs().keySet()),
            m.settings().isEmpty() ? null : m.settings().keySet().iterator().next(), m.game(),
            m.mods().isEmpty() ? null : m.mods().keySet().iterator().next(), m.keys(), deps, writeApplied(m));
        Files.deleteIfExists(list);
        return nextJar;
    }

    /** The rewrites that applied, for the next list: the running list's, plus this launch's on the classes saved again. */
    private static Set<String> writeApplied(Manifest m) {
        var out = new java.util.TreeSet<String>();
        for (String id : m.applied()) if (!recapture.contains(clsOf(id))) out.add(id);
        for (String id : FastTransform.applied) if (recapture.contains(clsOf(id))) out.add(id);
        return out;
    }

    private static String clsOf(String appliedId) { return appliedId.substring(appliedId.indexOf('|') + 1).replace('.', '/'); }

        /** Serving: how many classes really came from the jar, and whether any of them now calls more hooks than the jar's copy. */
    private static void verify(Instrumentation inst) throws Exception {
        var owners = new java.util.HashSet<String>();
        for (String p : savedPatches) owners.add(p.replace('.', '/'));
        long runs = redone.get(), ns = redoNs.get();   // before this check's own retransforms add to them
        int fromJar = 0, loaded = 0;
        var loadedServed = new LinkedHashSet<String>();
        for (Class<?> c : inst.getAllLoadedClasses()) {
            String n = c.getName().replace('.', '/');
            if (!served.contains(n)) continue;
            loaded++;
            loadedServed.add(n);
            if (fromWoven(c.getProtectionDomain().getCodeSource())) fromJar++;
        }
        Map<String, byte[]> now = capture(inst, loadedServed);
        int twice = 0;
        try (var saved = new JarFile(jar.toFile())) {
            for (var e : now.entrySet()) {
                byte[] was;
                try (var in = saved.getInputStream(saved.getJarEntry(e.getKey() + ".class"))) { was = in.readAllBytes(); }
                int a = hookCalls(was, owners), b = hookCalls(e.getValue(), owners);
                if (a != b && twice++ < 10) Log.say("wovenJar: " + e.getKey() + " calls " + b + " hooks, the jar's copy " + a);
            }
        }
        Log.say("wovenJar check: " + fromJar + " of " + loaded + " loaded classes came from the jar (" + served.size() + " in it); "
            + now.size() + " compared, " + twice + " with other hook calls");
        Log.say("wovenJar cost: our transformers redone on the originals " + runs + " times before the first frame, " + ns / 1_000_000
            + " ms of thread time (not wall time; a finished version would not pay it)");
    }
}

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
 * The Plan 33 I3 trial (devWovenDump, devWovenUse; off). One launch saves the final bytes of the game classes that ZombieBuddy and
 * PZ Butter change into woven.jar. A later launch with that jar first on the class path loads them from it, and nothing may weave
 * them again: the saved patch classes are left out of ZombieBuddy's list, and PZ Butter's own transformers run on the game's
 * original bytes (so every feature still arms itself) with their output thrown away. The point is to learn whether the game starts
 * like this, whether each hook still runs once, and whether the JVM's AOT cache then takes those classes.
 * The launcher is prepared by tools/woven_trial.py for one run and restored after it.
 */
@On(Threads.Kind.ANY)
public final class WovenJar {
    private WovenJar() {}

    enum Mode { OFF, DUMP, SERVE }

    static volatile Mode mode = Mode.OFF;
    /** Serving: the internal names in the jar, and the patch classes that are already inside them. */
    static volatile Set<String> served = Set.of();
    private static volatile Set<String> savedPatches = Set.of();
    private static volatile Path jar, list;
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
        served = savedPatches = Set.of();
        originals = name -> null;
        changed.clear();
        collected.clear();
        patchJars.clear();
        redone.set(0);
        redoNs.set(0);
    }

    /** True when the class path's first entry is the saved jar. */
    static boolean servedBy(String classPath, String separator) {
        String first = classPath.split(java.util.regex.Pattern.quote(separator), 2)[0].replace('\\', '/');
        return first.endsWith("/woven.jar") || first.equals("woven.jar");
    }

    /**
     * Premain, before any game class loads. With the saved jar on the class path the JVM will load from it whatever happens here, so
     * a jar that no longer matches its inputs, or one the settings did not ask for, stops the start: old patches must never run.
     */
    static void preInit() {
        boolean onPath = servedBy(System.getProperty("java.class.path", ""), java.io.File.pathSeparator);
        try {
            Path dir = Dirs.out("woven").toPath();
            jar = dir.resolve("woven.jar");
            list = dir.resolve("woven.txt");
            if (onPath) {
                if (!Settings.enabled || !Settings.flag("devWovenUse")) stop("woven.jar is on the class path but devWovenUse is off");
                Manifest m = read(list);
                String why = stale(m);
                if (why != null) stop("woven.jar is out of date: " + why);
                var game = new JarFile(m.game().toFile(), false);
                originals = name -> {
                    try {
                        JarEntry e = game.getJarEntry(name + ".class");
                        if (e == null) return null;
                        try (var in = game.getInputStream(e)) { return in.readAllBytes(); }
                    } catch (IOException io) { return null; }
                };
                served = m.classes();
                savedPatches = m.patches();
                mode = Mode.SERVE;
                Log.say("wovenJar: serving " + served.size() + " classes, leaving out " + savedPatches.size() + " patch classes");
            } else if (Settings.enabled && Settings.flag("devWovenDump")) {
                mode = Mode.DUMP;
                Log.say("wovenJar: this launch saves the woven classes at the first frame");
            }
        } catch (Throwable t) {
            if (onPath) stop("woven.jar cannot be checked: " + t);
            Log.say("wovenJar off: " + t);
        }
    }

    private static void stop(String why) {
        Log.say("wovenJar: " + why + ". Stopping the start; restore the launcher (tools/woven_trial.py restore) and launch again.");
        System.out.flush();
        Runtime.getRuntime().halt(3);
    }

    // ---- hooks ----

    /** Around every transformer of ours that weaves game classes. */
    static ClassFileTransformer wrap(ClassFileTransformer inner) {
        return new ClassFileTransformer() {
            @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes)
                    throws java.lang.instrument.IllegalClassFormatException {
                if (mode == Mode.SERVE && name != null && served.contains(name)) {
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
                if (out != null && mode == Mode.DUMP && name != null) changed.add(name);
                return out;
            }
        };
    }

    /** Site PatchEngine.collectPatches. With the trial off this is the scan cache's hook, as before. */
    public static Object patches(String pkg, ClassLoader loader) {
        if (mode == Mode.OFF) return ZbScan.patches(pkg, loader);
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
            Log.say("wovenJar: " + pkg + ": " + (all.size() - left.size()) + " of " + all.size() + " patch classes are in the jar");
            return left;
        } catch (Throwable t) {
            if (mode == Mode.SERVE) stop("the patch list for " + pkg + " cannot be filtered: " + t);   // weaving twice is not an option
            Log.say("wovenJar: " + pkg + ": " + t);
            return all;
        }
    }

    static List<Class<?>> without(List<Class<?>> all, Set<String> saved) {
        var left = new ArrayList<Class<?>>(all.size());
        for (Class<?> c : all) if (!saved.contains(c.getName())) left.add(c);
        return left;
    }

    // ---- what to save ----

    record Plan(Set<String> classes, Set<String> patches) {}

    /**
     * The classes to save and the patch classes then to leave out: what our transformers changed plus every patched class, without
     * ZombieBuddy's, the JDK's and our own, and without a class that has a delegating (non-advice) patch, whose set-up a jar cannot
     * carry. A patch class is left out only when its target is saved.
     */
    static Plan plan(List<Class<?>> patchClasses, Set<String> changedByUs) {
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
        classes.removeIf(n -> delegated.contains(n) || n.startsWith("me/zed_0xff/") || n.startsWith("java/") || n.startsWith("jdk/") || n.startsWith("pzbutter/"));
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

    record Manifest(Set<String> classes, Set<String> patches, Map<Path, String> inputs, Map<Path, String> settings, Path game) {}

    static void write(Path jarFile, Path listFile, Map<String, byte[]> classes, java.util.Collection<String> patches, List<Path> inputs, Path settings, Path game) throws Exception {
        Files.createDirectories(jarFile.getParent());
        Files.deleteIfExists(listFile);   // no list, no use: written last
        try (var out = new JarOutputStream(Files.newOutputStream(jarFile))) {
            for (var e : new TreeMap<>(classes).entrySet()) {
                out.putNextEntry(new JarEntry(e.getKey() + ".class"));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        var lines = new ArrayList<String>();
        lines.add("game\t" + game);
        for (Path p : inputs) lines.add("input\t" + hash(p) + "\t" + p);
        if (settings != null) lines.add("settings\t" + settingsHash(settings) + "\t" + settings);
        for (String c : new java.util.TreeSet<>(classes.keySet())) lines.add("class\t" + c);
        for (String p : patches) lines.add("patch\t" + p);
        Files.write(listFile, lines, StandardCharsets.UTF_8);
    }

    static Manifest read(Path listFile) throws IOException {
        var classes = new java.util.HashSet<String>();
        var patches = new java.util.HashSet<String>();
        var inputs = new java.util.LinkedHashMap<Path, String>();
        var settings = new java.util.LinkedHashMap<Path, String>();
        Path game = null;
        for (String line : Files.readAllLines(listFile, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t");
            switch (f[0]) {
                case "game" -> game = Path.of(f[1]);
                case "input" -> inputs.put(Path.of(f[2]), f[1]);
                case "settings" -> settings.put(Path.of(f[2]), f[1]);
                case "class" -> classes.add(f[1]);
                case "patch" -> patches.add(f[1]);
                default -> throw new IOException("unknown line: " + line);
            }
        }
        if (game == null || classes.isEmpty()) throw new IOException("incomplete list");
        return new Manifest(classes, patches, inputs, settings, game);
    }

    /** Why the jar no longer matches what it was made from, or null. */
    static String stale(Manifest m) {
        for (var e : m.inputs().entrySet()) {
            try {
                if (!hash(e.getKey()).equals(e.getValue())) return e.getKey().getFileName() + " changed";
            } catch (Exception x) {
                return e.getKey().getFileName() + " cannot be read";
            }
        }
        for (var e : m.settings().entrySet()) {
            try {
                if (!settingsHash(e.getKey()).equals(e.getValue())) return "the settings changed";
            } catch (Exception x) {
                return "the settings cannot be read";
            }
        }
        return null;
    }

    /** Every setting line but the trial's own two keys. */
    private static String settingsHash(Path p) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        for (String line : Files.readAllLines(p, StandardCharsets.ISO_8859_1))
            if (!line.startsWith("#") && !line.isBlank() && !line.startsWith("devWovenDump=") && !line.startsWith("devWovenUse="))
                sha.update((line.strip() + "\n").getBytes(StandardCharsets.ISO_8859_1));
        return HexFormat.of().formatHex(sha.digest());
    }

    private static String hash(Path p) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(p)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    // ---- the first frame ----

    /** Main thread, once every mod's patches are in: saves the classes, or checks the served ones. */
    static void atFirstFrame() {
        if (mode == Mode.OFF) return;
        try {
            Instrumentation inst = ZbAccess.instrumentation();
            if (mode == Mode.DUMP) dump(inst);
            else verify(inst);
        } catch (Throwable t) {
            Log.say("wovenJar: " + t);
        }
    }

    /**
     * The final bytes of these classes: a transformer registered now runs after every weaver installed so far, and a retransform
     * takes each class through the whole chain again.
     */
    private static Map<String, byte[]> capture(Instrumentation inst, Set<String> names) throws Exception {
        var got = new ConcurrentHashMap<String, byte[]>();
        ClassFileTransformer last = new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
                if (name != null && redefining != null && names.contains(name)) got.put(name, bytes.clone());
                return null;
            }
        };
        var batch = new ArrayList<Class<?>>();
        for (String n : names) {
            try {
                Class<?> c = Class.forName(n.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
                if (inst.isModifiableClass(c)) batch.add(c);
            } catch (Throwable t) {
                Log.say("wovenJar: " + n + " not saved: " + t);
            }
        }
        inst.addTransformer(last, true);
        try {
            for (Class<?> c : batch) {
                try { inst.retransformClasses(c); }
                catch (Throwable t) { got.remove(c.getName().replace('.', '/')); Log.say("wovenJar: " + c.getName() + " not saved: " + t); }
            }
        } finally { inst.removeTransformer(last); }
        return got;
    }

    private static void dump(Instrumentation inst) throws Exception {
        long t0 = System.nanoTime();
        List<Class<?>> all;
        synchronized (collected) { all = new ArrayList<>(collected); }
        Plan plan = plan(all, changed);
        Map<String, byte[]> got = capture(inst, plan.classes());
        Set<String> kept = plan(all, changed).patches();
        var patches = new ArrayList<String>();
        for (Class<?> c : all) {
            var p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null && kept.contains(c.getName()) && got.containsKey(p.className().replace('.', '/'))) patches.add(c.getName());
        }
        Path game = null;
        var inputs = new LinkedHashSet<Path>();
        synchronized (patchJars) { inputs.addAll(patchJars); }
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
        write(jar, list, got, patches, new ArrayList<>(inputs), Settings.file() == null ? null : Settings.file().toPath(), game);
        Log.say("wovenJar: saved " + got.size() + " of " + plan.classes().size() + " classes and " + patches.size() + " patch classes to " + jar
            + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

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
            var from = c.getProtectionDomain().getCodeSource();
            if (from != null && from.getLocation().getPath().endsWith("woven.jar")) fromJar++;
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

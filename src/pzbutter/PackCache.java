package pzbutter;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;

/**
 * packCache (boot class #2). DGVWindows3D registers its 17 packs at game boot and again at game start via
 * "./package.properties" (a deliberate re-order: "./" dodges Viewpoint's own raw-string dedup), so the second
 * registration re-reads, re-parses and re-resolves every manifest. Here the Pack built by the first load of a
 * (manifest file, mod name) pair is remembered, and a later load of the same pair re-adds that same Pack instead
 * of loading it again: PackRoots.add, pack.legacy, add (+ rebind) and PackModels.publish run exactly as the
 * duplicate pass would have run them, minus the file read, the parse and the per-model PackPath.resolve calls.
 * A file that went missing makes getCanonicalPath throw, the gate counts it and the original load runs.
 * Viewpoint is patched by class name, so every Viewpoint member here is reached through a MethodHandle looked
 * up at first use under privateLookupIn (the Gate.staticField pattern).
 */
public final class PackCache {
    public static final AddonGate gate = new AddonGate(Addons.VP, "packCache");

    private static final ConcurrentHashMap<String, Object> BY_KEY = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> BY_NAME = new ConcurrentHashMap<>();

    private static volatile MethodHandle fileOf;
    private static volatile MethodHandle rootOf;
    private static volatile MethodHandle publishOf;

    private PackCache() {}

    static String key(Object file) {
        try { return ((File) file).getCanonicalPath(); }
        catch (Throwable t) { return String.valueOf(file); }   // ponytail: missing file -> unusable key, lookup misses, original load runs
    }

    /** The Located's manifest File, through its public record accessor. */
    static File file(Object located) throws Throwable {
        Class<?> c = located.getClass();
        MethodHandle h = fileOf;
        if (h == null) h = fileOf = MethodHandles.privateLookupIn(c, MethodHandles.lookup())
                .findVirtual(c, "file", MethodType.methodType(File.class));
        return (File) h.invoke(located);
    }

    private static Path root(Object located) throws Throwable {
        Class<?> c = located.getClass();
        MethodHandle h = rootOf;
        if (h == null) h = rootOf = MethodHandles.privateLookupIn(c, MethodHandles.lookup())
                .findVirtual(c, "root", MethodType.methodType(Path.class));
        return (Path) h.invoke(located);
    }

    /** Enter of ModelPacks.load: true when the (file, name) pair was loaded before and the same Pack was re-added. */
    public static boolean hit(String name, Object located, boolean legacy) {
        if (!gate.on || located == null) return false;
        try {
            String k = key(file(located)) + "\n" + name;
            Object pack = BY_KEY.get(k);
            if (pack == null) return false;
            readd(located, legacy, pack);
            return true;
        } catch (Throwable t) {
            gate.fail(t);
            return false;   // original load runs: a missing file keeps its own error path
        }
    }

    /** The tail of the original load(), against the remembered Pack. */
    static void readd(Object located, boolean legacy, Object pack) throws Throwable {
        Class<?> packs = located.getClass().getDeclaringClass();   // viewpoint.packs.ModelPacks
        Class<?> packClass = pack.getClass();                      // ModelPacks$Pack

        MethodHandles.Lookup rootLk = MethodHandles.privateLookupIn(
                Class.forName("viewpoint.packs.PackRoots", false, packs.getClassLoader()), MethodHandles.lookup());
        rootLk.findStatic(rootLk.lookupClass(), "add", MethodType.methodType(void.class, Path.class)).invoke(root(located));

        VarHandle legacyH = MethodHandles.privateLookupIn(packClass, MethodHandles.lookup())
                .findVarHandle(packClass, "legacy", boolean.class);
        legacyH.set(pack, legacy);

        MethodHandles.Lookup packsLk = MethodHandles.privateLookupIn(packs, MethodHandles.lookup());
        packsLk.findStatic(packs, "add", MethodType.methodType(void.class, packClass)).invoke(pack);

        publish();
    }

    private static void publish() throws Throwable {
        MethodHandle h = publishOf;
        if (h == null) {
            Class<?> pm = Class.forName("viewpoint.render.PackModels", false, PackCache.class.getClassLoader());
            h = publishOf = MethodHandles.privateLookupIn(pm, MethodHandles.lookup())
                    .findStatic(pm, "publish", MethodType.methodType(void.class));
        }
        h.invoke();
    }

    /** Exit of ModelPacks.read: remember the fresh Pack for its (manifest file, name) pair. */
    public static void store(Object name, Object file, Object pack) {
        if (!gate.on || pack == null || file == null || name == null) return;
        try {
            String k = key(file) + "\n" + name;
            BY_KEY.putIfAbsent(k, pack);
            BY_NAME.putIfAbsent(String.valueOf(name), k);
        } catch (Throwable t) { gate.fail(t); }
    }

    /** Enter of ModelPacks.unregister: drop the pair so a later re-register loads fresh content. */
    public static void forget(String name) {
        try {
            String k = BY_NAME.remove(name);
            if (k != null) BY_KEY.remove(k);
        } catch (Throwable ignored) { }
    }

    /** Tests. */
    public static void clear() { BY_KEY.clear(); BY_NAME.clear(); }
    public static int size() { return BY_KEY.size(); }
}

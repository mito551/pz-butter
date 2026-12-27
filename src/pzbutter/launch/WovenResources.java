package pzbutter;


import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.jar.JarFile;

/**
 * wovenJar must look like the game plus its mods, only booting faster. The jar sits first on the class path, so a mod that reads a class
 * file as a resource (a compatibility check that hashes another mod's class, Size Matters on Viewpoint) would get the woven bytes. This
 * makes the class loader's findResource answer such a lookup with the entry of the jar the class came from, as without the jar. Class
 * loading itself does not go through findResource, so the woven class is still the one that runs; the one exception is askedByTheJvm.
 *
 * The patch is a few instructions in BuiltinClassLoader.findResource(String): the result goes through a BiFunction kept in a system
 * property (java.base cannot see our classes). findResources(String) (getResources) goes through the same function, entry by entry.
 */
final class WovenResources {
    private WovenResources() {}

    /**
     * Where the patched java.base code finds the function, by reflection through the system class loader. Not a system property: the game
     * casts every property to String as it lists them at start, so a function there crashed every launch from a woven jar.
     */
    public static final class Hook {
        private Hook() {}
        public static volatile BiFunction<String, Object, Object> fn;
    }
    private static final String TARGET = "jdk/internal/loader/BuiltinClassLoader";

    /** Set by install, read by observe. */
    private static volatile Path wovenJar;
    private static volatile List<Path> originalJars = List.of();

    /** First frame, report only (C-349 step 5): only runs under devWovenCheck so normal boots never open 10x jars on MainThread. */
    static void observe() {
        Path woven = wovenJar;
        if (woven == null || !Settings.flag("devWovenCheck")) return;
        try {
            var out = differences(woven, originalJars, ClassLoader.getSystemClassLoader(), 10);
            Log.say("wovenJar: observables " + (out.isEmpty() ? "match the original jars" : "differ: " + String.join("; ", out)));
        } catch (Throwable t) {
            Log.say("wovenJar: observables check: " + t);
        }
    }

    /** For up to {@code limit} classes held by both the woven jar and an original: resource bytes, code source and package version. */
    static List<String> differences(Path woven, List<Path> originals, ClassLoader loader, int limit) throws java.io.IOException {
        var out = new ArrayList<String>();
        try (var w = new JarFile(woven.toFile(), false)) {
            int seen = 0;
            for (var e : java.util.Collections.list(w.entries())) {
                if (seen == limit) break;
                String name = e.getName();
                if (!name.endsWith(".class")) continue;
                for (Path jar : originals) {
                    try (var o = WovenManifest.open(jar)) {
                        var oe = o.getEntry(name);
                        if (oe == null) continue;
                        seen++;
                        compare(name, jar, o, oe, loader, out);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static void compare(String name, Path jar, JarFile o, java.util.zip.ZipEntry oe, ClassLoader loader, List<String> out) {
        String cls = name.substring(0, name.length() - ".class".length()).replace('/', '.');
        try (var got = loader.getResourceAsStream(name); var want = o.getInputStream(oe)) {
            if (got == null || !java.util.Arrays.equals(got.readAllBytes(), want.readAllBytes())) out.add(cls + " resource bytes");
            Class<?> c = Class.forName(cls, false, loader);
            var source = c.getProtectionDomain().getCodeSource();
            if (source == null || !Files.isSameFile(Path.of(source.getLocation().toURI()), jar)) out.add(cls + " code source " + (source == null ? null : source.getLocation()));
            var manifest = o.getManifest();
            String version = manifest == null ? null : manifest.getMainAttributes().getValue(java.util.jar.Attributes.Name.IMPLEMENTATION_VERSION);
            if (!java.util.Objects.equals(version, c.getPackage().getImplementationVersion())) out.add(cls + " package version " + c.getPackage().getImplementationVersion());
        } catch (Throwable t) {
            out.add(cls + " " + t);
        }
    }

    /** Premain: only when a woven jar is on the class path. Never throws; a failure leaves the class loader as it was. */
    static void install(Instrumentation inst, String classPath, String separator) {
        try {
            var originals = new ArrayList<Path>();
            Path woven = null;
            for (String entry : WovenManifest.parseClasspath(classPath, separator)) {
                if (!entry.endsWith(".jar")) continue;
                if (WovenManifest.isWovenName(Path.of(entry).getFileName().toString())) woven = Path.of(entry).toAbsolutePath();
                else originals.add(Path.of(entry).toAbsolutePath());
            }
            if (woven == null || inst == null) return;
            // a JDK class that was redefined cannot be archived: the recording launch would lose BuiltinClassLoader and write no AOT file at all
            if (JvmFlags.isAotRecording(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments())) return;
            var files = new ConcurrentHashMap<Path, JarFile>();
            Hook.fn = (name, v) -> v instanceof URL u ? redirect(name, u, originals, files) : v instanceof java.util.Enumeration<?> en ? redirectAll(name, en, originals, files) : v;
            inst.addTransformer(new Patch(), true);
            inst.retransformClasses(Class.forName(TARGET.replace('/', '.')));
            originalJars = List.copyOf(originals);
            wovenJar = woven;
            Log.say("wovenJar: class files read as resources come from " + originals.size() + " original jar(s), not the woven one");
        } catch (Throwable t) {
            Hook.fn = null;
            Log.say("wovenJar: class files are read from the jar as resources: " + t);
        }
    }

    /** The URL the lookup of a class entry in a woven jar answers with: the same entry of the first other jar that has it, else the URL itself. */
    static URL redirect(String name, URL url, List<Path> originals, ConcurrentHashMap<Path, JarFile> files) {
        try {
            if (url == null || name == null || !name.endsWith(".class") || !"jar".equals(url.getProtocol())) return url;
            String spec = url.getPath();   // file:/dir/woven.jar!/pkg/Name.class
            int bang = spec.indexOf("!/");
            if (bang < 0) return url;
            String file = spec.substring(0, bang);
            if (!WovenManifest.isWovenName(file.substring(file.lastIndexOf('/') + 1))) return url;
            if (askedByTheJvm()) return url;
            List<Path> goesBack = WovenJar.jarsOf(name);
            for (Path jar : goesBack != null ? goesBack : originals) {
                JarFile jf = files.computeIfAbsent(jar, p -> {
                    try { return Files.isRegularFile(p) ? WovenManifest.open(p) : null; }
                    catch (Exception x) { return null; }
                });
                var entry = jf == null ? null : jf.getJarEntry(name);
                if (entry != null) return java.net.URI.create("jar:" + jar.toUri() + "!/" + entry.getRealName()).toURL();
            }
        } catch (Throwable t) { /* the woven entry is still a working answer */ }
        return url;
    }

    /**
     * C-522: a class from the startup cache has no class file at hand. While load hooks are installed the JVM reads it for them through
     * ClassLoader.getResourceAsByteArray (jars with Multi-Release, as the game's and so ours). With the original bytes there, one hook
     * that changes the class made the game run it without everything the saved copy holds.
     */
    private static boolean askedByTheJvm() {
        return StackWalker.getInstance().walk(frames -> frames.limit(12)
            .anyMatch(f -> f.getMethodName().equals("getResourceAsByteArray") && f.getClassName().equals("java.lang.ClassLoader")));
    }

    /** The enumeration findResources answers with, each URL as {@link #redirect} would give it. */
    static java.util.Enumeration<URL> redirectAll(String name, java.util.Enumeration<?> en, List<Path> originals, ConcurrentHashMap<Path, JarFile> files) {
        var out = new java.util.LinkedHashMap<String, URL>();   // the woven entry and the original now name one URL: list it once, as without the jar
        while (en.hasMoreElements()) { URL u = redirect(name, (URL) en.nextElement(), originals, files); out.putIfAbsent(u.toExternalForm(), u); }
        return java.util.Collections.enumeration(out.values());
    }

    /** findResource(String) and findResources(String) return through {@link Hook#fn}. */
    static byte[] patch(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        // one pass per method: two body transforms chained with andThen leave the class unchanged
        byte[] one = cf.transformClass(cf.parse(bytes), viaHook("findResource", "(Ljava/lang/String;)Ljava/net/URL;", ClassDesc.of("java.net.URL")));
        return cf.transformClass(cf.parse(one), viaHook("findResources", "(Ljava/lang/String;)Ljava/util/Enumeration;", ClassDesc.of("java.util.Enumeration")));
    }

    private static ClassTransform viaHook(String method, String desc, ClassDesc ret) {
        ClassDesc loader = ClassDesc.of("java.lang.ClassLoader"), cls = ClassDesc.of("java.lang.Class"), field = ClassDesc.of("java.lang.reflect.Field"),
            str = ClassDesc.of("java.lang.String"), obj = ClassDesc.of("java.lang.Object"), fn = ClassDesc.of("java.util.function.BiFunction");
        return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString(method) && m.methodType().equalsString(desc), (cb, e) -> {
            if (e instanceof ReturnInstruction r && r.opcode() == Opcode.ARETURN) {
                int found = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                java.lang.classfile.Label passThrough = cb.newLabel();
                cb.astore(found)
                  // Fast path: skip reflection completely for null results and non-.class resources (99% of findResource lookups)
                  .aload(found).ifnull(passThrough)
                  .aload(1).ifnull(passThrough)
                  .aload(1).ldc(".class").invokevirtual(str, "endsWith", MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_boolean, str)).ifeq(passThrough)
                  .invokestatic(loader, "getSystemClassLoader", MethodTypeDesc.of(loader))
                  .ldc(Hook.class.getName())
                  .invokevirtual(loader, "loadClass", MethodTypeDesc.of(cls, str))
                  .ldc("fn")
                  .invokevirtual(cls, "getField", MethodTypeDesc.of(field, str))
                  .aconst_null()
                  .invokevirtual(field, "get", MethodTypeDesc.of(obj, obj))
                  .checkcast(fn)
                  .aload(1).aload(found)
                  .invokeinterface(fn, "apply", MethodTypeDesc.of(obj, obj, obj))
                  .checkcast(ret)
                  .areturn()
                  .labelBinding(passThrough)
                  .aload(found).areturn();
            } else {
                cb.with(e);
            }
        });
    }

    private static final class Patch implements ClassFileTransformer {
        @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, java.security.ProtectionDomain pd, byte[] bytes) {
            if (!TARGET.equals(name)) return null;
            try { return patch(bytes); }
            catch (Throwable t) { Log.say("wovenJar: findResource patch: " + t); return null; }
        }
    }
}

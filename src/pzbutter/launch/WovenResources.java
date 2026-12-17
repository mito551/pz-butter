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
 * loading itself does not go through findResource, so the woven class is still the one that runs.
 *
 * The patch is a few instructions in BuiltinClassLoader.findResource(String): the result goes through a BiFunction kept in a system
 * property (java.base cannot see our classes). findResources(String) (getResources) goes through the same function, entry by entry.
 */
final class WovenResources {
    private WovenResources() {}

    static final String KEY = "pzb.woven.res";
    private static final String TARGET = "jdk/internal/loader/BuiltinClassLoader";

    /** Premain: only when a woven jar is on the class path. Never throws; a failure leaves the class loader as it was. */
    static void install(Instrumentation inst, String classPath, String separator) {
        try {
            var originals = new ArrayList<Path>();
            boolean woven = false;
            for (String entry : classPath.split(java.util.regex.Pattern.quote(separator))) {
                if (!entry.endsWith(".jar")) continue;
                if (WovenJar.isWovenName(Path.of(entry).getFileName().toString())) woven = true;
                else originals.add(Path.of(entry).toAbsolutePath());
            }
            if (!woven || inst == null) return;
            // a JDK class that was redefined cannot be archived: the recording launch would lose BuiltinClassLoader and write no AOT file at all
            for (String arg : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments())
                if (arg.startsWith("-XX:AOTCacheOutput=") || arg.equals("-XX:AOTMode=record")) return;
            var files = new ConcurrentHashMap<Path, JarFile>();
            System.getProperties().put(KEY, (BiFunction<String, Object, Object>) (name, v) -> v instanceof URL u ? redirect(name, u, originals, files) : v instanceof java.util.Enumeration<?> en ? redirectAll(name, en, originals, files) : v);
            inst.addTransformer(new Patch(), true);
            inst.retransformClasses(Class.forName(TARGET.replace('/', '.')));
            Log.say("wovenJar: class files read as resources come from " + originals.size() + " original jar(s), not the woven one");
        } catch (Throwable t) {
            System.getProperties().remove(KEY);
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
            if (!WovenJar.isWovenName(file.substring(file.lastIndexOf('/') + 1))) return url;
            for (Path jar : originals) {
                JarFile jf = files.computeIfAbsent(jar, p -> {
                    try { return Files.isRegularFile(p) ? new JarFile(p.toFile(), false) : null; }
                    catch (Exception x) { return null; }
                });
                if (jf != null && jf.getEntry(name) != null) return java.net.URI.create("jar:" + jar.toUri() + "!/" + name).toURL();
            }
        } catch (Throwable t) { /* the woven entry is still a working answer */ }
        return url;
    }

    /** The enumeration findResources answers with, each URL as {@link #redirect} would give it. */
    static java.util.Enumeration<URL> redirectAll(String name, java.util.Enumeration<?> en, List<Path> originals, ConcurrentHashMap<Path, JarFile> files) {
        var out = new java.util.LinkedHashMap<String, URL>();   // the woven entry and the original now name one URL: list it once, as without the jar
        while (en.hasMoreElements()) { URL u = redirect(name, (URL) en.nextElement(), originals, files); out.putIfAbsent(u.toExternalForm(), u); }
        return java.util.Collections.enumeration(out.values());
    }

    /** findResource(String) and findResources(String) return through the property's function. */
    static byte[] patch(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        // one pass per method: two body transforms chained with andThen leave the class unchanged
        byte[] one = cf.transformClass(cf.parse(bytes), viaProperty("findResource", "(Ljava/lang/String;)Ljava/net/URL;", ClassDesc.of("java.net.URL")));
        return cf.transformClass(cf.parse(one), viaProperty("findResources", "(Ljava/lang/String;)Ljava/util/Enumeration;", ClassDesc.of("java.util.Enumeration")));
    }

    private static ClassTransform viaProperty(String method, String desc, ClassDesc ret) {
        ClassDesc props = ClassDesc.of("java.util.Properties"), obj = ClassDesc.of("java.lang.Object"), fn = ClassDesc.of("java.util.function.BiFunction"),
            sys = ClassDesc.of("java.lang.System");
        return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString(method) && m.methodType().equalsString(desc), (cb, e) -> {
            if (e instanceof ReturnInstruction r && r.opcode() == Opcode.ARETURN) {
                int found = cb.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                cb.astore(found)
                  .invokestatic(sys, "getProperties", MethodTypeDesc.of(props))
                  .ldc(KEY)
                  .invokevirtual(props, "get", MethodTypeDesc.of(obj, obj))
                  .checkcast(fn)
                  .aload(1).aload(found)
                  .invokeinterface(fn, "apply", MethodTypeDesc.of(obj, obj, obj))
                  .checkcast(ret)
                  .areturn();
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

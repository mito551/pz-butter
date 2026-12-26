package pzbutter;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * ZombieBuddy preloads PZ Butter (mod.info javaPreload=true) at JVM start. Every game class our signatures name is loaded
 * then, and installing the patches retransforms it, which parses its class annotations. A class annotated with
 * zombie.network.PacketSetting brings that annotation's AntiCheat[] default: AntiCheat and ServerOptions initialise
 * before the game's Rand exists, ServerOptions stays broken, and the game dies at its first GameClient use (2026-11-04,
 * VehicleFullUpdatePacket in MpClientPatches). So no PZ Butter signature may name such a class; cast in the body instead.
 */
final class PreloadSafetyTest {
    private PreloadSafetyTest() {}

    /** Arch Task 10: ModPremain rejects a rule's corrupt output, gates the GL-pop pass on the game pass's keys, registers once. */
    static void modPremain() {
        var logged = new ArrayList<String>();
        ModPremain.Rule corrupt = new ModPremain.Rule() {
            @Override public String tag() { return "test"; }
            @Override public byte[] apply(String name, byte[] bytes, ClassLoader loader) { return new byte[] {1, 2, 3, 4}; }
        };
        ModPremain bad = new ModPremain(List.of(corrupt), logged::add);
        byte[] in = {9, 9, 9};
        assert bad.transform(null, null, "com/mod/X", null, null, in) == null : "a rule's corrupt output is rejected";
        assert logged.size() == 1 && logged.get(0).contains("left stock") : logged;

        var keys = new java.util.TreeSet<String>();
        for (Rewrites.R r : Rewrites.ALL) if (java.util.Arrays.asList(GlPops.CLASSES).contains(r.cls())) { keys.add(r.key()); keys.addAll(r.alsoBy()); }
        StringBuilder off = new StringBuilder("enabled=true\n");
        for (String k : keys) off.append(k).append('=').append(RewritesEnabledTest.offValue(k)).append('\n');
        SelfTest.load(off.toString());
        assert !GlPops.wanted() : "all five consumers off: the mod-class pass stays off";
        SelfTest.load(off + "glCounters=true\n");
        assert GlPops.wanted();

        var added = new ArrayList<java.lang.instrument.ClassFileTransformer>();
        FastTransform.Registrar reg = new FastTransform.Registrar() {
            @Override public void addTransformer(java.lang.instrument.ClassFileTransformer t, boolean r) { added.add(t); }
            @Override public Class<?>[] allLoadedClasses() { return new Class<?>[0]; }
            @Override public void retransform(Class<?> c) { }
        };
        ModPremain.install(null);   // no instrumentation: nothing, no throw
        SelfTest.load("enabled=true\n");
        ModPremain.install(reg);
        assert added.size() == 1 : "one transformer for every mod-class rule: " + added.size();
        SelfTest.load("enabled=true\n");
    }

    /** A class ZombieBuddy hooks and that surrounds one of ours must be loaded in premain, or its hooks are lost (all other Java mods missing, 2026-12-26). */
    static void hosts() throws Exception {
        var zb = new java.util.TreeSet<String>();
        Path jar = Path.of(me.zed_0xff.zombie_buddy.Patch.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var z = new java.util.zip.ZipFile(jar.toFile())) {
            for (var e : java.util.Collections.list(z.entries())) {
                if (!e.getName().matches("me/zed_0xff/zombie_buddy/patches/Patch_.*\\.class")) continue;
                var p = Class.forName(e.getName().substring(0, e.getName().length() - 6).replace('/', '.'), false, PreloadSafetyTest.class.getClassLoader())
                    .getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
                if (p != null) zb.add(p.className());
            }
        }
        assert zb.contains("zombie.ZomboidFileSystem") : "ZombieBuddy's own hooks were read: " + zb;
        var need = new java.util.TreeSet<String>();
        for (ModCompat.Target t : ModCompat.ours()) {
            int i = t.className().indexOf('$');
            if (i > 0 && zb.contains(t.className().substring(0, i))) need.add(t.className().substring(0, i));
        }
        assert need.equals(new java.util.TreeSet<>(Preload.HOSTS)) : "classes to load in premain: " + need + ", loaded: " + Preload.HOSTS;
        var asked = new ArrayList<String>();
        Preload.loadHosts(new ClassLoader(null) {
            @Override protected Class<?> findClass(String n) throws ClassNotFoundException { asked.add(n); throw new ClassNotFoundException(n); }
        });
        assert asked.equals(Preload.HOSTS) : "a missing class is no error: " + asked;
    }

    static void run() throws Exception {
        modPremain();
        hosts();
        assert annotatedPacketSetting(Class.forName("zombie.network.packets.vehicle.VehicleFullUpdatePacket", false,
            PreloadSafetyTest.class.getClassLoader())) : "check must see the annotation";
        Path root = Path.of(PreloadSafetyTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> bad = new ArrayList<>(), arrays = new ArrayList<>();
        List<Path> files;
        try (var s = Files.walk(root.resolve("pzbutter"))) { files = s.filter(f -> f.toString().endsWith(".class")).toList(); }
        for (Path p : files) {
            String name = root.relativize(p).toString().replace('/', '.').replaceAll("\\.class$", "");
            if (name.replaceAll("\\$.*", "").endsWith("Test")) continue;   // test classes are not in the shipped jar
            Class<?> c = Class.forName(name, false, PreloadSafetyTest.class.getClassLoader());
            Set<Class<?>> types = new HashSet<>();
            if (SelfTest.lean) try { c.getDeclaredMethods(); } catch (NoClassDefFoundError e) { continue; }   // a test's helper: the shipped classes compiled without the developer ones
            for (var m : c.getDeclaredMethods()) { types.add(m.getReturnType()); types.addAll(List.of(m.getParameterTypes())); }
            if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class))
                for (var m : c.getDeclaredMethods())
                    for (var q : m.getParameters())
                        if (q.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.Argument.class) && q.getType().isArray() && q.getType().getComponentType().isPrimitive())
                            arrays.add(name + "." + m.getName());
            for (var k : c.getDeclaredConstructors()) types.addAll(List.of(k.getParameterTypes()));
            for (var f : c.getDeclaredFields()) types.add(f.getType());
            for (Class<?> t : types) if (annotatedPacketSetting(t)) bad.add(name + " names " + t.getName());
        }
        assert arrays.isEmpty() : "ZombieBuddy looks for the element type of an array argument, so the patch never attaches; declare it Object: " + arrays;
        assert bad.isEmpty() : "signatures that load @PacketSetting classes at preload: " + bad;
    }

    /** Read from the class file: getDeclaredAnnotations would itself initialise AntiCheat. */
    static boolean annotatedPacketSetting(Class<?> t) throws Exception {
        while (t.isArray()) t = t.getComponentType();
        if (t.isPrimitive() || !t.getName().startsWith("zombie.")) return false;
        try (var in = t.getClassLoader().getResourceAsStream(t.getName().replace('.', '/') + ".class")) {
            if (in == null) return false;
            return ClassFile.of().parse(in.readAllBytes()).findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(a -> a.annotations().stream().anyMatch(x -> x.className().stringValue().equals("Lzombie/network/PacketSetting;")))
                .orElse(false);
        }
    }
}

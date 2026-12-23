package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** A class that asks where its jar is, or is asked about by a mod jar, stays out of the woven jar (C-349). */
final class SelfLocateTest {
    static void run() throws Exception {
        Path jar = Files.createTempFile("asker", ".jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("Asker.class"));
            out.write(bytes(Asker.class));
            out.closeEntry();
        }
        Map<String, byte[]> got = new HashMap<>();
        got.put("self", bytes(Asker.class));
        got.put("java/util/HashMap", bytes(HashMap.class));
        got.put("java/util/TreeMap", bytes(java.util.TreeMap.class));
        got.put("java/util/ArrayList", bytes(java.util.ArrayList.class));
        WovenJar.dropSelfLocating(got, Set.of(jar));
        assert got.keySet().equals(Set.of("java/util/ArrayList")) : got.keySet();
    }

    /** Its own class, so that the names this test checks are not among its texts. */
    static final class Asker {
        static Object asks() { return HashMap.class.getProtectionDomain().getCodeSource(); }

        static Object asksByName() throws Exception { return Class.forName("java.util.TreeMap").getProtectionDomain().getCodeSource(); }
    }

    private static byte[] bytes(Class<?> c) throws Exception {
        try (var in = ClassLoader.getSystemResourceAsStream(c.getName().replace('.', '/') + ".class")) {
            return in.readAllBytes();
        }
    }
}

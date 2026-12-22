package pzbutter;

import java.util.HashMap;
import java.util.Map;

/** A class that asks where its own jar is stays out of the woven jar (C-349). */
final class SelfLocateTest {
    static void run() throws Exception {
        Map<String, byte[]> got = new HashMap<>();
        got.put("self", bytes(SelfLocateTest.class));
        got.put("plain", bytes(HashMap.class));
        WovenJar.dropSelfLocating(got);
        assert got.keySet().equals(java.util.Set.of("plain")) : got.keySet();
    }

    static Object where() { return SelfLocateTest.class.getProtectionDomain().getCodeSource(); }

    private static byte[] bytes(Class<?> c) throws Exception {
        try (var in = ClassLoader.getSystemResourceAsStream(c.getName().replace('.', '/') + ".class")) {
            return in.readAllBytes();
        }
    }
}

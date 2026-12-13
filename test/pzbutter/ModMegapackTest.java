package pzbutter;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Unit tests for ModMegapack: binary archive build, mmap open, fingerprint validation, binary search, and InputStreamReader slice. */
final class ModMegapackTest {
    private ModMegapackTest() {}

    static void run() throws Exception {
        ModMegapack.resetForTest();
        Path tmp = Files.createTempDirectory("pzb-mpack");
        try {
            Path f1 = tmp.resolve("a.lua");
            Path f2 = tmp.resolve("b.txt");
            Files.writeString(f1, "local x = 42\nreturn x\n");
            Files.writeString(f2, "module Base { item Test {} }\n");
            Path packFile = tmp.resolve("mods.pzbpack");

            String k1 = ModMegapack.normalize(f1.toString());
            String k2 = ModMegapack.normalize(f2.toString());
            int n = ModMegapack.build(packFile, "fp-v1", Map.of(k1, f1, k2, f2));
            assert n == 2 : n;
            assert Files.isRegularFile(packFile);

            // Stale fingerprint returns null
            assert ModMegapack.open(packFile, "fp-v2") == null : "stale fingerprint must reject";

            // Matching fingerprint maps cleanly and serves exact bytes
            ModMegapack.Pack p = ModMegapack.open(packFile, "fp-v1");
            assert p != null && p.keys().length == 2;
            ModMegapack.setPackForTest(p);
            ModMegapack.guard.on = true;

            InputStreamReader r1 = ModMegapack.tryOpenReader(f1.toString(), false);
            assert r1 != null;
            try (BufferedReader br = new BufferedReader(r1)) {
                assert "local x = 42".equals(br.readLine());
                assert "return x".equals(br.readLine());
            }
            assert ModMegapack.hits.sum() == 1;

            // Non-eligible extension returns null
            assert ModMegapack.tryOpenReader(tmp.resolve("tex.png").toString(), false) == null;
            // Missing file returns null and increments misses
            assert ModMegapack.tryOpenReader(tmp.resolve("missing.lua").toString(), false) == null;
            assert ModMegapack.misses.sum() == 1;
        } finally {
            ModMegapack.guard.on = false;
            ModMegapack.resetForTest();
            SelfTest.delete(tmp.toFile());
        }
    }
}

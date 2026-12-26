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
            // a file the pack can never hold (missing, empty) is no reason to write the pack again; one it can hold is
            assert ModMegapack.tryOpenReader(tmp.resolve("missing.lua").toString(), false) == null;
            assert ModMegapack.tryOpenReader(Files.createFile(tmp.resolve("empty.lua")).toString(), false) == null;
            assert ModMegapack.misses.sum() == 0 : ModMegapack.misses.sum();
            assert ModMegapack.tryOpenReader(Files.writeString(tmp.resolve("new.lua"), "x = 1\n").toString(), false) == null;
            assert ModMegapack.misses.sum() == 1 : ModMegapack.misses.sum();

            assert !ModMegapack.worthPacking(1, 6334) && !ModMegapack.worthPacking(0, 5) : "a few files that always miss do not write the pack again";
            assert ModMegapack.worthPacking(64, 6334) && ModMegapack.worthPacking(1, 2) : "an updated mod does";

            // a mod update: the file on disk differs from the packed copy, by size or by date alone
            var packed = Files.getLastModifiedTime(f1);
            Files.writeString(f1, "local x = 43 -- new\n");
            assert ModMegapack.tryOpenReader(f1.toString(), false) == null : "another size: the file on disk is read";
            Files.writeString(f1, "local x = 43\nreturn x\n");
            Files.setLastModifiedTime(f1, java.nio.file.attribute.FileTime.fromMillis(packed.toMillis() + 2000));
            assert ModMegapack.tryOpenReader(f1.toString(), false) == null : "same size, another date: the file on disk is read";
            Files.delete(f2);
            assert ModMegapack.tryOpenReader(f2.toString(), false) == null : "a file that is gone is not served";
            assert ModMegapack.guard.on : "and none of that counts as a failure";

            // the next pack holds every file read this launch, served from the pack or not
            Path f3 = tmp.resolve("c.lua");
            Files.writeString(f2, "again\n");
            Files.writeString(f3, "third\n");
            ModMegapack.resetForTest();
            assert ModMegapack.build(packFile, "local", Map.of(k2, f2)) == 1;
            ModMegapack.packPath = packFile;
            ModMegapack.setPackForTest(ModMegapack.open(packFile, "local"));
            assert ModMegapack.tryOpenReader(f2.toString(), false) != null && ModMegapack.tryOpenReader(f3.toString(), false) == null;
            assert ModMegapack.recorded() == 2 : "a hit is kept for the next pack too: " + ModMegapack.recorded();
        } finally {
            ModMegapack.guard.on = false;
            ModMegapack.resetForTest();
            SelfTest.delete(tmp.toFile());
        }
    }
}

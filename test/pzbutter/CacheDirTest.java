package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

final class CacheDirTest {
    static void run() throws Exception {
        cacheDirCreatesAndKeys();
        cacheDirClearsOnOtherBuild();
        cacheDirCorruptKeyClears();
        hash64Stable();
    }

    private static Path root() throws Exception { return Files.createTempDirectory("pzb-cache"); }

    static void cacheDirCreatesAndKeys() throws Exception {
        Path r = root();
        Path d = CacheDir.of(r, "x", "k1");
        assert Files.isDirectory(d) : "dir made";
        assert Files.readString(d.resolve("build.key")).equals("k1") : "key written";
    }

    static void cacheDirClearsOnOtherBuild() throws Exception {
        Path r = root();
        Path d = CacheDir.of(r, "x", "k1");
        Files.writeString(d.resolve("f.bin"), "data");
        assert Files.exists(CacheDir.of(r, "x", "k1").resolve("f.bin")) : "same build keeps files";
        d = CacheDir.of(r, "x", "k2");
        assert !Files.exists(d.resolve("f.bin")) : "other build clears";
        assert Files.readString(d.resolve("build.key")).equals("k2") : "new key";
    }

    static void cacheDirCorruptKeyClears() throws Exception {
        Path r = root();
        Path d = CacheDir.of(r, "x", "k1");
        Files.writeString(d.resolve("f.bin"), "data");
        Files.writeString(d.resolve("build.key"), "k");   // truncated
        d = CacheDir.of(r, "x", "k1");
        assert !Files.exists(d.resolve("f.bin")) : "truncated key clears";
        Files.delete(d.resolve("build.key"));
        Files.writeString(d.resolve("g.bin"), "x");
        d = CacheDir.of(r, "x", "k1");
        assert !Files.exists(d.resolve("g.bin")) : "missing key clears";
    }

    static void hash64Stable() {
        assert CacheDir.hash64("abc", 1) == CacheDir.hash64("abc", 1) : "stable";
        assert CacheDir.hash64("abc", 1) != CacheDir.hash64("abd", 1) : "one char";
        assert CacheDir.hash64("abc", 1) != CacheDir.hash64("abc", 2) : "seed";
    }
}

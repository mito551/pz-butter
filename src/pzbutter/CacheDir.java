package pzbutter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Stream;

/** Disk caches under ~/Zomboid/pzbutter/cache/<sub>/. Each dir holds build.key; another build (game revision or PZ Butter jar) empties it. */
public final class CacheDir {
    private CacheDir() {}

    private static String buildKey;

    /** The directory for a cache, created lazily, emptied when the build changed. Once per sub per run. Never throws; null on any failure: callers treat it as a miss. */
    public static Path of(String sub) {
        return MEMO.computeIfAbsent(sub, k -> { Path p = of(Dirs.out("cache").toPath(), k, key()); return p == null ? NONE : p; }) == NONE ? null
            : MEMO.get(sub);
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Path> MEMO = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Path NONE = Path.of("");

    /** Test seam: explicit root and build key. */
    static synchronized Path of(Path root, String sub, String key) {
        Path d = root.resolve(sub);
        try {
            Files.createDirectories(d);
            Path kf = d.resolve("build.key");
            String have = Files.isRegularFile(kf) ? Files.readString(kf) : null;
            if (!key.equals(have)) {
                try (Stream<Path> s = Files.list(d)) {
                    for (Path p : (Iterable<Path>) s::iterator) deleteTree(p);
                }
                Files.writeString(kf, key);
            }
        } catch (IOException | RuntimeException e) {
            Log.say("cache " + sub + ": " + e);
            return null;
        }
        return d;
    }

    private static void deleteTree(Path p) throws IOException {
        if (Files.isDirectory(p)) try (Stream<Path> s = Files.list(p)) { for (Path c : (Iterable<Path>) s::iterator) deleteTree(c); }
        Files.deleteIfExists(p);
    }

    private static synchronized String key() {
        if (buildKey == null) buildKey = Preload.gameRevision() + ":" + jarSha();
        return buildKey;
    }

    private static String jarSha() {
        try {
            var loc = CacheDir.class.getProtectionDomain().getCodeSource().getLocation();
            Path p = Path.of(loc.toURI());
            if (!Files.isRegularFile(p)) return "dev" + java.util.UUID.randomUUID();   // no jar to hash: never reuse a cache
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(p)) { md.update(in.readAllBytes()); }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) { return "unknown" + java.util.UUID.randomUUID(); }
    }

    /** 64-bit FNV-1a over the chars with a seed; two seeds make the 128-bit file keys. */
    public static long hash64(CharSequence s, long seed) {
        long h = 0xcbf29ce484222325L ^ (seed * 0x9E3779B97F4A7C15L);
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        h ^= h >>> 32; h *= 0x9E3779B97F4A7C15L; h ^= h >>> 29;
        return h;
    }
}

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

    /** Like of(sub), but emptied when key changes instead of the build: for a cache that must outlive mod updates. */
    public static Path of(String sub, String key) {
        Path d = MEMO.computeIfAbsent(sub + "\0" + key, k -> { Path p = of(Dirs.out("cache").toPath(), sub, key); return p == null ? NONE : p; });
        return d == NONE ? null : d;
    }

    // ---- the one cache writer ----

    private static final java.util.concurrent.LinkedBlockingQueue<Runnable> TASKS = new java.util.concurrent.LinkedBlockingQueue<>();
    private static final java.util.concurrent.atomic.AtomicLong queuedBytes = new java.util.concurrent.atomic.AtomicLong();
    private static Thread writer;

    /** Writes data to file off this thread (temp file, atomic rename). False, and nothing queued, when the bytes waiting would pass maxQueuedBytes. */
    public static boolean queueWrite(Path file, byte[] data, long maxQueuedBytes) {
        return queueWrite(file, data, maxQueuedBytes, () -> { });
    }

    static boolean queueWrite(Path file, byte[] data, long maxQueuedBytes, Runnable written) {
        if (queuedBytes.addAndGet(data.length) > maxQueuedBytes) {
            queuedBytes.addAndGet(-data.length);
            return false;
        }
        queueTask(() -> {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try {
                Files.write(tmp, data);
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                written.run();
            } catch (IOException e) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }   // a failed write is a later miss
            } finally {
                queuedBytes.addAndGet(-data.length);
            }
        });
        return true;
    }

    static boolean canQueue(long bytes, long maxQueuedBytes) {
        return queuedBytes.get() + bytes <= maxQueuedBytes;
    }

    /** Runs a task on the writer thread, after the writes queued before it. */
    static synchronized void queueTask(Runnable task) {
        if (writer == null) {
            writer = Threads.daemon(() -> {
                for (;;) {
                    try {
                        TASKS.take().run();
                    } catch (InterruptedException e) {
                        return;
                    } catch (Throwable t) {
                        // a cache is never worth a dead writer
                    }
                }
            }, "PZButter-cache-writer");
            writer.start();
        }
        TASKS.add(task);
    }

    /** Test seam: returns once everything queued before this call has run. */
    static void flushWrites() throws InterruptedException {
        var done = new java.util.concurrent.CountDownLatch(1);
        queueTask(done::countDown);
        if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("cache writer stuck");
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
                // C-321: which part of the key changed (game revision or jar hash, 12 characters each) and where the jar came from
                Log.say("cache " + sub + " emptied: build key " + brief(have) + " -> " + brief(key) + (have == null ? " (first use)" : "") + ", jar " + jarPath());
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

    private static String brief(String k) {
        if (k == null) return "none";
        int i = k.indexOf(':');
        return i < 0 ? k : k.substring(0, i) + ":" + k.substring(i + 1, Math.min(k.length(), i + 13));
    }

    private static String jarPath() {
        try { return String.valueOf(CacheDir.class.getProtectionDomain().getCodeSource().getLocation()); }
        catch (Throwable t) { return "unknown"; }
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

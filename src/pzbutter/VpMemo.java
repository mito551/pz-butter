package pzbutter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Viewpoint's {@code PackPath.real(Path)} makes the path absolute and normal and, when it exists, resolves it with
 * {@code toRealPath()}: one file-system call per call. Here an existing path's result is remembered per normalised absolute path;
 * a missing path is never remembered (a file may appear later). Every 64th hit of a path runs the original and compares.
 */
public final class VpMemo {
    private VpMemo() {}

    private record Entry(Path result, AtomicInteger hits) {}

    private static final ConcurrentHashMap<String, Entry> MAP = new ConcurrentHashMap<>();
    private static final AtomicLong DIFFER = new AtomicLong();
    private static final ThreadLocal<String> VERIFYING = new ThreadLocal<>();

    static String key(Path p) { return p.toAbsolutePath().normalize().toString(); }

    /** The remembered result, or null (a miss, or the 64th hit of this path: the original runs and store() compares). */
    public static Path lookup(Path p) {
        String k = key(p);
        Entry e = MAP.get(k);
        if (e == null) return null;
        if (e.hits().incrementAndGet() % 64 == 0) { VERIFYING.set(k); return null; }
        return e.result();
    }

    /** After the original returned normally: remember the result when the path exists, or compare it on a verify call. */
    public static void store(Path p, Path result) {
        String k = key(p);
        String v = VERIFYING.get();
        VERIFYING.remove();
        Entry old = MAP.get(k);
        if (old != null && k.equals(v)) {   // a verify call
            if (!old.result().equals(result)) { DIFFER.incrementAndGet(); MAP.put(k, new Entry(result, old.hits())); }
            return;
        }
        if (Files.exists(Path.of(k), LinkOption.NOFOLLOW_LINKS)) MAP.put(k, new Entry(result, new AtomicInteger()));   // ponytail: one OS call per missed path
    }

    /** Differences found by verify calls (tests). */
    public static long differ() { return DIFFER.get(); }
}

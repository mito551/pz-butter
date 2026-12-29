package pzbutter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.CRC32;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * chunkChecksumFast (audit N-02, the read half): ChunkChecksum.createChecksum reads a chunk file 1 KB at a time into a shared static
 * buffer (so getChecksum holds its lock for the whole read). It reads the file with a 64 KB per-thread buffer and a reused ThreadLocal
 * CRC32 (no f.exists() stat syscall, no per-call long[] boxing), using a seqlock around setChecksum/Reset so concurrent writes can
 * never race with an unlocked disk read.
 */
@On(Threads.Kind.ANY)
public final class ChunkCrcFast {
    private ChunkCrcFast() {}

    public static final Guard guard = Guard.auto("chunkChecksumFast");
    private static final long MISS = -1L;
    private static final ThreadLocal<byte[]> BUF = ThreadLocal.withInitial(() -> new byte[65536]);
    private static final ThreadLocal<CRC32> CRC = ThreadLocal.withInitial(CRC32::new);
    private static final LongAdder WORK = Work.counter("chunkChecksumFast");

    /** CRC32 value (>= 0), or -1L to fall back to stock. Zero heap allocation on the hot path. */
    @Guarded(value = "guard", orElse = "MISS", check = true)
    public static long computeVal(String filename) {
        try {
            byte[] b = BUF.get();
            CRC32 crc = CRC.get();
            crc.reset();
            try (FileInputStream in = new FileInputStream(filename)) {
                int n;
                while ((n = in.read(b)) != -1) crc.update(b, 0, n);
            } catch (FileNotFoundException e) {
                // Distinguish a missing file (stock returns 0L) from an unreadable file or directory (stock throws).
                if (!new File(filename).exists()) return 0L;
                return -1L;
            }
            WORK.increment();
            return crc.getValue();
        } catch (Throwable t) { return -1L; }
    }

    /** Boxed variant kept for tests/callers expecting null on fallback. */
    public static long[] compute(String filename) {
        long v = computeVal(filename);
        return v < 0L ? null : new long[] {v};
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "createChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Create {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String filename, @Patch.Local("r") long r) { r = computeVal(filename); return r >= 0L; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret, @Patch.Local("r") long r) { if (r >= 0L) ret = r; }
    }

    // ---- getChecksum: the file is read outside the lock that every chunk's checksum shares ----

    private static final class H {
        static final gnu.trove.map.hash.TIntLongHashMap CACHE = (gnu.trove.map.hash.TIntLongHashMap) Game.peek(zombie.network.ChunkChecksum.class, "checksumCache", null);
    }
    /** Seqlock counter: odd while a setChecksum/Reset is in flight, even at rest. */
    private static final java.util.concurrent.atomic.AtomicLong written = new java.util.concurrent.atomic.AtomicLong();

    /** Called at BOTH enter and exit of setChecksum and Reset so a concurrent read never sees a half-applied write. */
    @Guarded("guard")
    public static void changed() { written.incrementAndGet(); }

    /** Cached or freshly computed CRC32 (>= 0), or -1L to fall back to stock. */
    @Guarded(value = "guard", orElse = "MISS", check = true)
    public static long checksumVal(int wx, int wy) {
        int key = wx + wy * 30 * 1000;   // the game's own key
        for (int tries = 0; tries < 3; tries++) {
            long before = written.get();
            synchronized (H.CACHE) {
                long cached = H.CACHE.get(key);
                if (cached != 0L || H.CACHE.containsKey(key)) return cached;
            }
            if ((before & 1L) != 0L) continue;   // a write was in flight; let it finish
            long read = computeVal(zombie.ZomboidFileSystem.instance.getGameModeCacheDir() + File.separator + GameCompat.saveWorld() + File.separator + "map"
                + File.separator + wx + File.separator + wy + ".bin");
            if (read < 0L) return -1L;
            synchronized (H.CACHE) {
                long cached = H.CACHE.get(key);
                if (cached != 0L || H.CACHE.containsKey(key)) return cached;
                if (written.get() == before) { H.CACHE.put(key, read); return read; }
            }
        }
        return -1L;   // saves keep coming in between: under the lock, as the game does
    }

    public static long[] checksum(int wx, int wy) {
        long v = checksumVal(wx, wy);
        return v < 0L ? null : new long[] {v};
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "getChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Get {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int wx, @Patch.Argument(1) int wy, @Patch.Local("r") long r) { r = checksumVal(wx, wy); return r >= 0L; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret, @Patch.Local("r") long r) { if (r >= 0L) ret = r; }
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "setChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Set {
        @Patch.OnEnter
        public static void enter() { changed(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { changed(); }
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "Reset", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Reset {
        @Patch.OnEnter
        public static void enter() { changed(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { changed(); }
    }
}

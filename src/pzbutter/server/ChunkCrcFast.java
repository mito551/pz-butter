package pzbutter;

import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.CRC32;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * chunkChecksumFast (audit N-02, the read half): ChunkChecksum.createChecksum reads a chunk file 1 KB at a time into a shared static
 * buffer (so getChecksum holds its lock for the whole read). It reads the file with a 64 KB per-thread buffer and its own CRC32: the
 * same value with a sixty-fourth of the read calls. Any failure leaves the stock method to run, so a missing or unreadable file
 * behaves exactly as before (missing file: 0, other errors: the IOException).
 */
@On(Threads.Kind.ANY)
public final class ChunkCrcFast {
    private ChunkCrcFast() {}

    public static final Guard guard = new Guard("chunkChecksumFast");
    private static final ThreadLocal<byte[]> BUF = ThreadLocal.withInitial(() -> new byte[65536]);
    private static final LongAdder WORK = Work.counter("chunkChecksumFast");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** The CRC32 of the file in a one-element array, or null to let the stock method run. */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static long[] compute(String filename) {
        try {
            File f = new File(filename);
            if (!f.exists()) return new long[] {0L};
            CRC32 crc = new CRC32();
            byte[] b = BUF.get();
            try (FileInputStream in = new FileInputStream(f)) {
                int n;
                while ((n = in.read(b)) != -1) crc.update(b, 0, n);
            }
            WORK.increment();
            return new long[] {crc.getValue()};
        } catch (Throwable t) { return null; }
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "createChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Create {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String filename, @Patch.Local("r") long[] r) { r = compute(filename); return r != null; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret, @Patch.Local("r") long[] r) { if (r != null) ret = r[0]; }
    }

    // ---- getChecksum: the file is read outside the lock that every chunk's checksum shares ----

    private static final class H {
        static final gnu.trove.map.hash.TIntLongHashMap CACHE = (gnu.trove.map.hash.TIntLongHashMap) Game.peek(zombie.network.ChunkChecksum.class, "checksumCache", null);
    }
    private static final java.util.concurrent.atomic.AtomicLong written = new java.util.concurrent.atomic.AtomicLong();   // setChecksum and Reset calls

    /** A checksum was set or all were dropped: a file read before that may not be stored any more. */
    @Guarded("guard")
    public static void changed() { written.incrementAndGet(); }

    /** The checksum in a one-element array, or null to let the stock method run. */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static long[] checksum(int wx, int wy) {
        int key = wx + wy * 30 * 1000;   // the game's own key
        for (int tries = 0; tries < 3; tries++) {
            long before = written.get();
            synchronized (H.CACHE) { if (H.CACHE.containsKey(key)) return new long[] {H.CACHE.get(key)}; }
            long[] read = compute(zombie.ZomboidFileSystem.instance.getGameModeCacheDir() + File.separator + zombie.core.Core.gameSaveWorld() + File.separator + "map"
                + File.separator + wx + File.separator + wy + ".bin");
            if (read == null) return null;
            synchronized (H.CACHE) {
                if (H.CACHE.containsKey(key)) return new long[] {H.CACHE.get(key)};   // a save of this chunk was faster: its checksum is the newer one
                if (written.get() == before) { H.CACHE.put(key, read[0]); return read; }
            }
        }
        return null;   // saves keep coming in between: under the lock, as the game does
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "getChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Get {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int wx, @Patch.Argument(1) int wy, @Patch.Local("r") long[] r) { r = checksum(wx, wy); return r != null; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret, @Patch.Local("r") long[] r) { if (r != null) ret = r[0]; }
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "setChecksum", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Set {
        @Patch.OnEnter
        public static void enter() { changed(); }
    }

    @Patch(className = "zombie.network.ChunkChecksum", methodName = "Reset", strictMatch = true)
    @Uses({"chunkChecksumFast"})
    public static class Reset {
        @Patch.OnEnter
        public static void enter() { changed(); }
    }
}

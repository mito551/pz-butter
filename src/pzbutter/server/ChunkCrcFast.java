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
}

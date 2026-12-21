package pzbutter;

import java.nio.file.Files;
import java.util.zip.CRC32;

/** chunkChecksumFast: oracle (the CRC32 of random files of several sizes equals CRC32 over the bytes; a missing file is 0) and probe (guard off or unreadable: null, the stock method runs). */
public final class ChunkCrcFastTest {
    static void run() throws Exception {
        boolean was = ChunkCrcFast.guard.on;
        ChunkCrcFast.guard.on = true;
        java.nio.file.Path dir = Files.createTempDirectory("pzb-crc");
        try {
            java.util.Random r = new java.util.Random(4);
            for (int size : new int[] {0, 1, 1023, 1024, 65535, 65536, 65537, 300_000}) {
                byte[] d = new byte[size];
                r.nextBytes(d);
                java.nio.file.Path f = dir.resolve("c" + size + ".bin");
                Files.write(f, d);
                CRC32 want = new CRC32();
                want.update(d);
                long[] got = ChunkCrcFast.compute(f.toString());
                assert got != null && got[0] == want.getValue() : size;
            }
            long[] none = ChunkCrcFast.compute(dir.resolve("missing.bin").toString());
            assert none != null && none[0] == 0L : "a missing file is 0, as stock";
            assert ChunkCrcFast.compute(dir.toString()) == null : "unreadable (a directory): the stock method runs and throws";
            ChunkCrcFast.guard.on = false;
            assert ChunkCrcFast.compute(dir.resolve("c1.bin").toString()) == null : "guard off: stock runs";
        } finally {
            ChunkCrcFast.guard.on = was;
            try (var s = Files.list(dir)) { for (var p : (Iterable<java.nio.file.Path>) s::iterator) Files.deleteIfExists(p); }
            Files.deleteIfExists(dir);
        }
        System.out.println("ChunkCrcFastTest ok");
    }
}

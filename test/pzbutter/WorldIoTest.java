package pzbutter;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.Random;

import zombie.iso.IsoLot;
import zombie.util.BufferedRandomAccessFile;

/** Plan 24f checks: the fast lot read must equal the stock reader byte for byte. Run from SelfTest.main. */
final class WorldIoTest {
    private WorldIoTest() {}

    static void run() throws Exception {
        int32MatchesStock();
        int16MatchesStock();
        sentinelCannotCollide();
        straddleFallsBack();
        eofFromStock();
        takeAdvancesLikeStock();
        plainFileFallsBack();
        bindFailureIsOff();
        guardOffIsStock();
    }

    // the whole file read as a mix of fast reads and stock fallback must equal a stock-only read, position for position
    static void takeAdvancesLikeStock() throws Exception {
        File f = write(randomBytes(40_000, 7L));
        LotRead.guard.on = true;
        long takesBefore = LotRead.fastTakes;
        try (RandomAccessFile fast = new BufferedRandomAccessFile(f, "r", 64);      // a small window, so reads straddle constantly
             RandomAccessFile stock = new BufferedRandomAccessFile(f, "r", 64)) {
            for (int i = 0; i < 10_000; i++) {
                long s = i % 2 == 0 ? IsoLot.readInt(stock) : IsoLot.readShort(stock);
                long v = i % 2 == 0 ? LotRead.take32(fast) : LotRead.take16(fast);
                if (v == LotRead.NONE) v = i % 2 == 0 ? IsoLot.readInt(fast) : IsoLot.readShort(fast);
                if (v != s) throw new AssertionError("value " + i + ": stock " + s + ", fast " + v);
                if (fast.getFilePointer() != stock.getFilePointer())
                    throw new AssertionError("position " + i + ": stock " + stock.getFilePointer() + ", fast " + fast.getFilePointer());
            }
            // an inert feature would pass every value check above by falling back on every read
            if (LotRead.fastTakes - takesBefore < 5_000)
                throw new AssertionError("only " + (LotRead.fastTakes - takesBefore) + " fast reads took");
        } finally { LotRead.guard.on = false; }
    }

    static void plainFileFallsBack() throws Exception {
        LotRead.guard.on = true;
        try (RandomAccessFile raf = new RandomAccessFile(write(randomBytes(64, 3L)), "r")) {
            long before = raf.getFilePointer();
            if (LotRead.take32(raf) != LotRead.NONE) throw new AssertionError("a plain file took a fast read");
            if (raf.getFilePointer() != before) throw new AssertionError("the plain file moved");
        } finally { LotRead.guard.on = false; }
    }

    static void bindFailureIsOff() {
        if (LotRead.bind(WorldIoTest.class)) throw new AssertionError("bound the fields of a class that has none");
        if (LotRead.bind(null)) throw new AssertionError("bound null");
    }

    static void guardOffIsStock() throws Exception {
        LotRead.guard.on = false;
        try (RandomAccessFile raf = new BufferedRandomAccessFile(write(randomBytes(64, 4L)), "r", 32)) {
            long before = raf.getFilePointer();
            if (LotRead.take32(raf) != LotRead.NONE) throw new AssertionError("took a read with the key off");
            if (raf.getFilePointer() != before) throw new AssertionError("the position moved with the key off");
        }
    }

    private static byte[] randomBytes(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    private static File write(byte[] bytes) throws Exception {
        File f = File.createTempFile("lotread", ".bin");
        f.deleteOnExit();
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) { raf.write(bytes); }
        return f;
    }

    // 10,000 random 4-byte groups: our read equals the one IsoLot.readInt builds from the same bytes
    static void int32MatchesStock() throws Exception {
        byte[] bytes = randomBytes(40_000, 1L);
        File f = write(bytes);
        try (RandomAccessFile raf = new BufferedRandomAccessFile(f, "r", 8192)) {
            for (int i = 0; i < 10_000; i++) {
                long stock = IsoLot.readInt(raf);
                long fast = LotRead.int32(bytes, i * 4, bytes.length);
                if (stock != fast) throw new AssertionError("int32 @" + i + ": stock " + stock + ", fast " + fast);
            }
        }
    }

    static void int16MatchesStock() throws Exception {
        byte[] bytes = randomBytes(20_000, 2L);
        File f = write(bytes);
        try (RandomAccessFile raf = new BufferedRandomAccessFile(f, "r", 8192)) {
            for (int i = 0; i < 10_000; i++) {
                long stock = IsoLot.readShort(raf);
                long fast = LotRead.int16(bytes, i * 2, bytes.length);
                if (stock != fast) throw new AssertionError("int16 @" + i + ": stock " + stock + ", fast " + fast);
            }
        }
    }

    // a top-bit value is still an ordinary int, never the sentinel
    static void sentinelCannotCollide() throws Exception {
        for (byte[] group : new byte[][] {{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, {0, 0, 0, (byte) 0x80}}) {
            File f = write(group);
            long stock;
            try (RandomAccessFile raf = new BufferedRandomAccessFile(f, "r", 8192)) { stock = IsoLot.readInt(raf); }
            long fast = LotRead.int32(group, 0, group.length);
            if (fast == LotRead.NONE) throw new AssertionError("sentinel taken for " + stock);
            if (fast != stock) throw new AssertionError("stock " + stock + ", fast " + fast);
            if ((int) fast != fast) throw new AssertionError("not an int: " + fast);
        }
    }

    static void straddleFallsBack() {
        byte[] buf = new byte[8];
        if (LotRead.int32(buf, 5, 8) != LotRead.NONE) throw new AssertionError("straddle read a value");
        if (LotRead.int32(buf, 4, 8) == LotRead.NONE) throw new AssertionError("exact fit refused");
        if (LotRead.int16(buf, 7, 8) != LotRead.NONE) throw new AssertionError("short straddle read a value");
        if (LotRead.int16(buf, 6, 8) == LotRead.NONE) throw new AssertionError("short exact fit refused");
    }

    // short of four bytes we return NONE, so stock runs and throws its own EOFException
    static void eofFromStock() throws Exception {
        byte[] bytes = {1, 2, 3};
        if (LotRead.int32(bytes, 0, bytes.length) != LotRead.NONE) throw new AssertionError("read past the end");
        boolean threw = false;
        try (RandomAccessFile raf = new BufferedRandomAccessFile(write(bytes), "r", 8192)) {
            IsoLot.readInt(raf);
        } catch (java.io.EOFException expected) { threw = true; }
        if (!threw) throw new AssertionError("stock did not throw at the end");
    }
}

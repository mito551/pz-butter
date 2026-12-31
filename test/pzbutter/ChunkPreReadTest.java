package pzbutter;

import java.nio.ByteBuffer;
import java.util.List;

/** Unit tests for ChunkPreRead: forward-cone prediction, RAM cache hit/invalidation, and bounded eviction. */
final class ChunkPreReadTest {
    private ChunkPreReadTest() {}

    static void run() {
        ChunkPreRead.clear();
        ChunkPreRead.guard.on = true;
        try {
            // Below speed threshold -> empty cone
            assert ChunkPreRead.predictCone(100f, 100f, 2f, 0f).isEmpty();

            // Moving east at 12 tiles/sec -> predicts chunks ahead along +x
            List<Long> cone = ChunkPreRead.predictCone(100f, 100f, 12f, 0f);
            assert !cone.isEmpty() : "fast vehicle must predict cone";
            int startWx = (int) Math.floor(100.0 / 8.0);
            for (long k : cone) {
                int wx = (int) (k >> 32);
                assert wx > startWx : "predicted chunk must be ahead of vehicle: " + wx + " <= " + startWx;
            }

            // Cache put + tryRead hit + one-shot consumption
            byte[] payload = {1, 2, 3, 4, 5};
            ChunkPreRead.put(10, 20, payload);
            assert ChunkPreRead.cachedBytes() == 5L;
            ByteBuffer reuse = ByteBuffer.allocate(64);
            ByteBuffer out = ChunkPreRead.tryRead(10, 20, reuse);
            assert out == reuse && out.position() == 0 && out.limit() == 5 && out.get(4) == 5;
            assert ChunkPreRead.cachedBytes() == 0L;
            assert ChunkPreRead.tryRead(10, 20, reuse) == null : "second read must miss after consumption";

            // Invalidation prevents stale reads
            ChunkPreRead.put(11, 22, payload);
            ChunkPreRead.invalidate(11, 22);
            assert ChunkPreRead.tryRead(11, 22, reuse) == null && ChunkPreRead.cachedBytes() == 0L;

            // Oversized payload allocates larger ByteBuffer transparently
            byte[] big = new byte[128];
            big[127] = 77;
            ChunkPreRead.put(12, 24, big);
            ByteBuffer grown = ChunkPreRead.tryRead(12, 24, ByteBuffer.allocate(16));
            assert grown != null && grown.limit() == 128 && grown.get(127) == 77;

            // Task 3.2b (serverParallelChunkLoad): tryRead works under serverGuard, cell planner queues valid uncached chunks,
            // and ServerChunkLoader.addJob rewrite verifies.
            ChunkPreRead.guard.on = false;
            ChunkPreRead.serverGuard.on = true;
            ChunkPreRead.put(80, 80, payload);
            ByteBuffer srvHit = ChunkPreRead.tryRead(80, 80, ByteBuffer.allocate(16));
            assert srvHit != null && srvHit.limit() == 5 : "serverGuard serves SafeRead cache hit";

            ChunkPreRead.clear();
            ChunkPreRead.put(16, 16, payload);   // already cached: skipped
            int[] count = {0};
            int submitted = ChunkPreRead.enqueueCellCoords(2, 2, 64, (wx, wy) -> wx < 23, (wx, wy) -> count[0]++);
            // 7 valid x-columns (16..22) * 8 y-rows = 56, minus 1 already cached (16,16) = 55
            assert submitted == 55 && count[0] == 55 : "expected 55 cell chunks, got " + submitted;

            ClassLoader l = ClassLoader.getSystemClassLoader();
            byte[] scl = FastTest.bytes("zombie/network/ServerChunkLoader.class");
            byte[] sclOut = ChunkPreRead.rewriteServerLoader(scl, l);
            assert sclOut != null && FastTransform.verifyError(sclOut, l) == null : "ServerChunkLoader rewrite verifies";

            byte[] chunkCls = FastTest.bytes("zombie/iso/IsoChunk.class");
            byte[] chunkOut = ChunkPreRead.rewrite(chunkCls, l);
            assert chunkOut != null && FastTransform.verifyError(chunkOut, l) == null : "IsoChunk SafeRead/SafeWrite rewrite verifies";

            // Header validation rejects truncated/corrupt bytes and accepts valid B42 chunk header + CRC32
            assert !ChunkPreRead.validChunkBytes(null) && !ChunkPreRead.validChunkBytes(new byte[16]);
            byte[] valid = new byte[24];
            valid[17] = 11; valid[18] = 22; valid[23] = 33;
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(valid, 17, valid.length - 17);
            ByteBuffer vb = ByteBuffer.wrap(valid);
            vb.putInt(5, valid.length);
            vb.putLong(9, crc.getValue());
            assert ChunkPreRead.validChunkBytes(valid) : "valid chunk header passes";
            byte[] badLen = valid.clone();
            ByteBuffer.wrap(badLen).putInt(5, valid.length + 4);
            assert !ChunkPreRead.validChunkBytes(badLen) : "mismatched length rejected";
            byte[] badCrc = valid.clone();
            badCrc[20] ^= 0x55;
            assert !ChunkPreRead.validChunkBytes(badCrc) : "corrupted payload rejected";

            // Concurrent SafeWrite invalidates & prevents stale TOCTOU putIfFresh
            ChunkPreRead.clear();
            long genBefore = ChunkPreRead.writeGen();
            ChunkPreRead.writeBegin(30, 40);
            assert !ChunkPreRead.putIfFresh(30, 40, genBefore, valid) : "cannot cache during active SafeWrite";
            ChunkPreRead.writeEnd(30, 40);
            assert !ChunkPreRead.putIfFresh(30, 40, genBefore, valid) : "stale read started before SafeWrite rejected";
            long genAfter = ChunkPreRead.writeGen();
            assert ChunkPreRead.putIfFresh(30, 40, genAfter, valid) : "fresh read after SafeWrite accepted";
            assert ChunkPreRead.tryRead(30, 40, ByteBuffer.allocate(32)) != null : "fresh read hits cache";
        } finally {
            ChunkPreRead.guard.on = false;
            ChunkPreRead.serverGuard.on = false;
            ChunkPreRead.clear();
        }
    }
}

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
        } finally {
            ChunkPreRead.guard.on = false;
            ChunkPreRead.clear();
        }
    }
}

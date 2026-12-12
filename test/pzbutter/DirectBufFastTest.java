package pzbutter;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

/** Unit tests for DirectBufFast: slab pooling, calloc zero-skip, non-POT fallback, live-byte accounting, and trim. */
final class DirectBufFastTest {
    private DirectBufFastTest() {}

    static void run() {
        DirectBufFast.resetForTest();
        AtomicInteger allocs = new AtomicInteger(), callocs = new AtomicInteger(), zeros = new AtomicInteger(), frees = new AtomicInteger();
        DirectBufFast.ops = new DirectBufFast.Ops() {
            @Override public ByteBuffer alloc(int size) { allocs.incrementAndGet(); return ByteBuffer.allocateDirect(size); }
            @Override public ByteBuffer calloc(int size) { callocs.incrementAndGet(); return ByteBuffer.allocateDirect(size); }
            @Override public void zero(ByteBuffer buf, int val) {
                zeros.incrementAndGet();
                for (int i = 0; i < buf.capacity(); i++) buf.put(i, (byte) val);
            }
            @Override public void free(ByteBuffer buf) { frees.incrementAndGet(); }
        };
        try {
            // Bucket classification
            assert DirectBufFast.bucket(4096) == 0;
            assert DirectBufFast.bucket(16_777_216) == DirectBufFast.BUCKETS - 1;
            assert DirectBufFast.bucket(2048) == -1;
            assert DirectBufFast.bucket(6000) == -1 : "non-POT must not pool";

            DirectBufFast.guard.on = true;
            DirectBufFast.maxPoolBytes = 65536L;

            // Fresh allocation uses calloc and skips redundant zeroIfNeeded
            ByteBuffer b1 = DirectBufFast.acquire(16384);
            DirectBufFast.zeroIfNeeded(b1, 0);
            assert callocs.get() == 1 && zeros.get() == 0 : "calloc already zeroed";
            assert DirectBufFast.liveBytesOrNeg() == 16384L;

            // Release recycles into slab pool; re-acquire reuses same buffer and zeroes outside any lock
            b1.put(0, (byte) 42);
            DirectBufFast.release(b1);
            assert DirectBufFast.liveBytesOrNeg() == 0L;
            assert DirectBufFast.pooledBytes.get() == 16384L;
            assert frees.get() == 0;

            ByteBuffer b2 = DirectBufFast.acquire(16384);
            assert b2 == b1 : "recycled exact POT slab";
            DirectBufFast.zeroIfNeeded(b2, 0);
            assert zeros.get() == 1 && b2.get(0) == 0 : "recycled slab zeroed";
            assert DirectBufFast.hits.sum() == 1 && DirectBufFast.misses.sum() == 1;

            // Non-POT buffer is freed immediately on release
            ByteBuffer odd = DirectBufFast.acquire(5000);
            DirectBufFast.zeroIfNeeded(odd, 0);
            assert DirectBufFast.liveBytesOrNeg() == 16384L + 5000L;
            DirectBufFast.release(odd);
            assert frees.get() == 1 && DirectBufFast.liveBytesOrNeg() == 16384L;

            // Trim returns idle pooled slabs down to target
            DirectBufFast.release(b2);
            assert DirectBufFast.pooledBytes.get() == 16384L;
            long trimmed = DirectBufFast.trim(0L);
            assert trimmed == 16384L && DirectBufFast.pooledBytes.get() == 0L && frees.get() == 2;

            // Off state passes straight through to alloc/zero/free
            DirectBufFast.guard.on = false;
            assert DirectBufFast.liveBytesOrNeg() == -1L && !DirectBufFast.skipDestroy();
            ByteBuffer stock = DirectBufFast.acquire(4096);
            DirectBufFast.zeroIfNeeded(stock, 0);
            DirectBufFast.release(stock);
            assert allocs.get() == 1 && zeros.get() == 2 && frees.get() == 3;
        } finally {
            DirectBufFast.guard.on = false;
            DirectBufFast.resetForTest();
        }
    }
}

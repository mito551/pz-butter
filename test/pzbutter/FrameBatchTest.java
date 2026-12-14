package pzbutter;

import java.util.concurrent.atomic.AtomicIntegerArray;

/** C3: the reusable Batch and Phase.runChunked. */
final class FrameBatchTest {
    private FrameBatchTest() {}

    static void run() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        try {
            int[] ns = {2, 3, 17, 5, 64, 2, 200, 9, 1, 33};
            for (int round = 0; round < 1000; round++) {
                int n = ns[round % ns.length] + round % 7;      // varying n, larger and smaller than the last
                AtomicIntegerArray seen = new AtomicIntegerArray(n);
                FrameBatch.run(n, i -> seen.incrementAndGet(i));
                for (int i = 0; i < n; i++) assert seen.get(i) == 1 : "round " + round + " index " + i + " ran " + seen.get(i);
            }
            for (int n : new int[] {0, 1, 5, 31, 32, 33, 100}) for (int chunk : new int[] {1, 4, 32}) {
                AtomicIntegerArray seen = new AtomicIntegerArray(Math.max(n, 1));
                new FrameBatch.Phase<Object>(Object::new).runChunked(n, chunk, (c, i) -> seen.incrementAndGet(i));
                for (int i = 0; i < n; i++) assert seen.get(i) == 1 : "chunked n=" + n + " chunk=" + chunk + " index " + i;
            }
            long before = FrameBatch.suppressed.get();
            boolean threw = false;
            try { FrameBatch.run(40, i -> { throw new IllegalStateException("x" + i); }); }
            catch (IllegalStateException e) { threw = true; }
            assert threw && FrameBatch.suppressed.get() - before == 39 : "first rethrown, the other 39 counted";
            AtomicIntegerArray after = new AtomicIntegerArray(10);
            FrameBatch.run(10, i -> after.incrementAndGet(i));
            for (int i = 0; i < 10; i++) assert after.get(i) == 1 : "the reused batch is clean after an error";
            var pipe = FrameBatch.startPipe(12, i -> {});
            assert pipe != null;
            for (int k = 0; k < 12; k++) pipe.await(k);
            pipe.finish();
            AtomicIntegerArray again = new AtomicIntegerArray(6);
            FrameBatch.run(6, i -> again.incrementAndGet(i));
            for (int i = 0; i < 6; i++) assert again.get(i) == 1 : "plain batch after an ordered one";

            int[] ended = {0};
            var hold = new java.util.concurrent.CountDownLatch(1);
            var left = FrameBatch.startPipe(2, i -> { try { hold.await(); } catch (InterruptedException e) { throw new AssertionError(e); } });
            left.behind(() -> { ended[0]++; left.finish(); });
            assert FrameBatch.startPipe(4, i -> {}) == null && ended[0] == 0 : "a flight still running keeps the pool, and nobody waits for it";
            hold.countDown();
            Thread.sleep(200);                                             // both tasks end
            var next = FrameBatch.startPipe(4, i -> {});
            assert next != null && ended[0] == 1 : "a finished flight left behind is ended by the next batch: ended " + ended[0];
            next.finish();
        } finally {
            FrameBatch.stopForTest();
            LuaGate.resetForTest();
        }
        System.out.println("[FrameBatchTest] ok");
    }
}

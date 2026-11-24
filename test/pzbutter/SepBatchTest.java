package pzbutter;

import java.util.List;

/** K7 separateParallel: the worker scan, the list table and the stand-down rules (the push arithmetic is the game's own, replayed on live positions). */
final class SepBatchTest {
    private SepBatchTest() {}

    /** Zombie i (an Object[]{i}) keeps neighbours i*10+1 .. i*10+(i%4); i%7 == 6 meets a non-zombie (stock). */
    static final class Fake implements SepBatch.Scan {
        int throwFor = -1;
        @Override public boolean scan(Object z, List<Object> out) {
            int i = (Integer) ((Object[]) z)[0];
            if (i == throwFor) throw new IllegalStateException("boom");
            if (i % 7 == 6) return false;
            for (int k = 1; k <= i % 4; k++) out.add("n" + (i * 10 + k));
            return true;
        }
    }

    static void run() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        try {
            for (int n : new int[] {1, 5, 33, 200}) {
                Object[] zs = fill(n).clone();
                SepBatch.run(new Fake(), n);
                for (int i = 0; i < n; i++) {
                    int s = SepBatch.find(zs[i]);
                    assert s >= 0 : "every scanned zombie has a slot " + i;
                    boolean stock = i % 7 == 6;
                    assert stock == bail(s) : "a non-zombie neighbour means stock: " + i;
                    assert count(s) == (stock ? 0 : i % 4) : n + " " + i + " " + count(s);
                    for (int k = 0; k < count(s); k++) assert ("n" + (i * 10 + k + 1)).equals(item(s, k)) : "stock order";
                }
                assert SepBatch.find(new Object[] {0}) == -1 : "a zombie that was not scanned";
                SepBatch.finish();
                assert SepBatch.find(zs[0]) == -1 : "dropped after the bucket";
            }
            boolean threw = false;
            Fake f = new Fake();
            f.throwFor = 3;
            fill(10);
            try { SepBatch.run(f, 10); } catch (RuntimeException e) { threw = true; }
            assert threw : "a scan's throw reaches prepare, which stands down";
            SepBatch.finish();
        } finally { FrameBatch.stopForTest(); LuaGate.resetForTest(); }
        System.out.println("SepBatchTest ok");
    }

    /** The batch reads its zombies from SepBatch.zs: the test fills it the way prepare does. */
    private static Object[] fill(int n) {
        if (SepBatch.zsForTest().length < n) SepBatch.growForTest(n);
        Object[] z = SepBatch.zsForTest();
        for (int i = 0; i < n; i++) z[i] = new Object[] {i};
        return z;
    }

    private static boolean bail(int s) { return SepBatch.bailForTest(s); }
    private static int count(int s) { return SepBatch.countForTest(s); }
    private static Object item(int s, int k) { return SepBatch.itemForTest(s, k); }
}

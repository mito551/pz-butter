import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Object[] chunks = new Object[300]; for (int i = 0; i < 300; i++) chunks[i] = "c" + i;
        for (int w = 0; w < 6; w++) { change(chunks, 300, 8, 300); steady(chunks, 20000); }
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = change(chunks, 300, 8, 3000);
        System.out.println("scenario=lighting_change_300_chunks_budget8 ns_per_change=" + (median(t) / 3000.0));
        for (int k = 0; k < 7; k++) t[k] = change(chunks, 300, 0, 3000);
        System.out.println("scenario=lighting_change_300_chunks_all ns_per_change=" + (median(t) / 3000.0));
        for (int k = 0; k < 7; k++) t[k] = steady(chunks, 200000);
        System.out.println("scenario=select1_take6 ns_per_frame=" + (median(t) / 200000.0));
    }
    // one counter change: put 300 chunks x 3 levels, then select budget at a time and take every level, until the queue is empty
    static long change(Object[] chunks, int n, int budget, int reps) {
        long t = System.nanoTime(); int s = 0;
        for (int r = 0; r < reps; r++) {
            var q = new Impl.DirtyQueue();
            for (int i = 0; i < n; i++) q.put(1000L + i * 7919L, chunks[i], 0b111L << 32);
            while (!q.isEmpty()) {
                var sel = q.select(budget, (c, m) -> m);
                for (var k : new ArrayList<>(sel.keySet())) for (int l = 0; l < 3; l++) if (Impl.take(sel, k, l)) s++;
            }
        }
        sink += s; return System.nanoTime() - t;
    }
    // a steady frame: a queue of 40 chunks, one is selected and its 3 levels are taken, then 3 more are put
    static long steady(Object[] chunks, int reps) {
        var q = new Impl.DirtyQueue(); for (int i = 0; i < 40; i++) q.put(i, chunks[i], 0b111L << 32);
        long t = System.nanoTime(); int s = 0; long next = 40;
        for (int r = 0; r < reps; r++) {
            var sel = q.select(1, (c, m) -> m);
            for (var k : new ArrayList<>(sel.keySet())) for (int l = 0; l < 3; l++) if (Impl.take(sel, k, l)) s++;
            for (int i = 0; i < 1; i++) { q.put(next, chunks[(int) (next % 300)], 0b111L << 32); next++; }
        }
        sink += s; return System.nanoTime() - t;
    }
}

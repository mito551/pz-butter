import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    interface Scenario { void render(Impl.ReadSet rs); }
    public static void main(String[] a) {
        Random r = new Random(5);
        // scenario 1: 3 tables with 60 string keys each, 2000 reads with many repeats
        Object[] t3 = {new Object(), new Object(), new Object()};
        String[] sk = new String[60];
        for (int i = 0; i < 60; i++) sk[i] = "key" + i;
        int[] s1t = new int[2000], s1k = new int[2000];
        for (int i = 0; i < 2000; i++) { s1t[i] = r.nextInt(3); s1k[i] = r.nextInt(60); }
        // scenario 2: 200 tables with 3 keys each (below the index), 1500 reads
        Object[] t200 = new Object[200];
        for (int i = 0; i < 200; i++) t200[i] = new Object();
        int[] s2t = new int[1500], s2k = new int[1500];
        for (int i = 0; i < 1500; i++) { s2t[i] = r.nextInt(200); s2k[i] = r.nextInt(3); }
        // scenario 3: 30 tables, 12 numeric keys each (boxed doubles), 3000 reads, locality (bursts on one table)
        Object[] t30 = new Object[30];
        for (int i = 0; i < 30; i++) t30[i] = new Object();
        Double[] dk = new Double[12];
        for (int i = 0; i < 12; i++) dk[i] = (double) (i + 1);
        int[] s3t = new int[3000], s3k = new int[3000];
        int cur = 0;
        for (int i = 0; i < 3000; i++) { if (r.nextInt(8) == 0) cur = r.nextInt(30); s3t[i] = cur; s3k[i] = r.nextInt(12); }
        Scenario[] sc = {
            rs -> { for (int i = 0; i < 2000; i++) rs.add(t3[s1t[i]], sk[s1k[i]], i); },
            rs -> { for (int i = 0; i < 1500; i++) rs.add(t200[s2t[i]], sk[s2k[i]], i); },
            rs -> { for (int i = 0; i < 3000; i++) rs.add(t30[s3t[i]], dk[s3k[i]], i); }};
        String[] names = {"three_big_tables", "many_small_tables", "bursts_numeric"};
        int[] reads = {2000, 1500, 3000};
        for (int s = 0; s < 3; s++) {
            Impl.ReadSet rs = new Impl.ReadSet(true, Impl.ReadSet.INDEX_AT);
            for (int w = 0; w < 4000; w++) { sc[s].render(rs); sink += rs.size(); rs.clear(); }
            long[] t = new long[9];
            for (int k = 0; k < 9; k++) {
                long t0 = System.nanoTime();
                for (int w = 0; w < 3000; w++) { sc[s].render(rs); sink += rs.size(); rs.clear(); }
                t[k] = System.nanoTime() - t0;
            }
            System.out.println("scenario=" + names[s] + " ns_per_read=" + String.format("%.2f", median(t) / (3000.0 * reads[s])));
        }
    }
}

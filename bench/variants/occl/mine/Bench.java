import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        int w = 60, h = 60;
        Random r = new Random(5);
        int[][] cells = new int[3][w * h];
        for (int i = 0; i < w * h; i++) { cells[0][i] = -32; cells[1][i] = 6; cells[2][i] = r.nextInt(3) == 0 ? -32 : 6; }
        int[] xs0 = new int[64], ys0 = new int[64];
        for (int i = 0; i < 64; i++) { xs0[i] = 20 + (i & 7) + 3; ys0[i] = 20 + (i >> 3) + 3; }
        Impl.Source src = (z, xs, ys) -> { System.arraycopy(xs0, 0, xs, 0, 64); System.arraycopy(ys0, 0, ys, 0, 64); return 64; };
        String[] names = {"none_occluded", "all_occluded", "mixed", "cheap_first_hit"};
        for (int w2 = 0; w2 < 6; w2++) for (int s = 0; s < 4; s++) run(new Impl.Grid(cells[s == 3 ? 0 : s], 0, 0, w - 1, h - 1), s == 3, src, 30000);
        for (int s = 0; s < 4; s++) {
            var g = new Impl.Grid(cells[s == 3 ? 0 : s], 0, 0, w - 1, h - 1);
            long[] t = new long[7];
            for (int k = 0; k < 7; k++) t[k] = run(g, s == 3, src, 60000);
            System.out.println("scenario=" + names[s] + " ns_per_count=" + (median(t) / 60000.0));
        }
    }
    static long run(Impl.Grid g, boolean cheap, Impl.Source src, int reps) {
        long t = System.nanoTime();
        int acc = 0;
        for (int i = 0; i < reps; i++) acc += Impl.count(g, cheap, 0, 1, src);
        sink += acc;
        return System.nanoTime() - t;
    }
}

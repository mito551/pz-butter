import java.util.*;
public class Bench {
    static double sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        for (int[] cfg : new int[][] {{3, 0, 10}, {3, 2, 10}, {8, 2, 64}, {5, 1, 3}}) {
            int points = cfg[0], mode = cfg[1], scale = cfg[2];
            for (int w = 0; w < 30; w++) run(points, mode, scale, 40);
            long[] t = new long[7];
            for (int k = 0; k < 7; k++) t[k] = run(points, mode, scale, 200);
            System.out.println("scenario=cell_p" + points + "_m" + mode + "_s" + scale + " us_per_cell=" + (median(t) / 200.0 / 1000.0));
        }
    }
    static long run(int points, int mode, int scale, int cells) {
        long t = System.nanoTime();
        for (int c = 0; c < cells; c++) sink += Impl.cellNoise(1234567L, points, mode, scale, c % 40, c / 40)[c & 1023];
        return System.nanoTime() - t;
    }
}

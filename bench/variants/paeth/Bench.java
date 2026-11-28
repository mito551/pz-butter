import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(2);
        for (int width : new int[] {256, 2048}) {
            int len = 1 + width * 4;
            byte[] src = new byte[len], prev = new byte[len];
            r.nextBytes(src); r.nextBytes(prev);
            byte[] cur = new byte[len];
            int rows = 4_000_000 / width;
            for (int w = 0; w < 5; w++) run(src, cur, prev, len, rows / 4);
            long[] t = new long[7];
            for (int k = 0; k < 7; k++) t[k] = run(src, cur, prev, len, rows);
            System.out.println("scenario=row_" + width + "px ns_per_pixel=" + (median(t) / ((double) rows * width)));
        }
    }
    static long run(byte[] src, byte[] cur, byte[] prev, int len, int rows) {
        long t = 0; int c = 0;
        for (int i = 0; i < rows; i++) { System.arraycopy(src, 0, cur, 0, len); long s = System.nanoTime(); Impl.paeth4(cur, prev, len); t += System.nanoTime() - s; c += cur[len - 1]; }
        sink += c; return t;
    }
}

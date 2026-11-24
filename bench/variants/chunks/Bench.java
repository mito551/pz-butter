import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(2);
        int[][] windows = new int[4096][4];
        for (int i = 0; i < 4096; i++) { int x = 1000 + r.nextInt(600), y = 3000 + r.nextInt(600); windows[i][0] = x; windows[i][1] = y; windows[i][2] = x + 4; windows[i][3] = y + 4; }
        for (int rep = 0; rep < 3; rep++) { scen(40, windows, 200000, r); scen(120, windows, 200000, r); }
        for (int vc : new int[] {0, 40, 120}) {
            long[] t = new long[7]; for (int k = 0; k < 7; k++) t[k] = scen(vc, windows, 2_000_000, new Random(7));
            System.out.println("scenario=query_" + vc + "_vehicle_chunks ns_per_query=" + (median(t) / 2_000_000.0));
        }
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) { Impl s = new Impl(); Random q = new Random(5); long x = System.nanoTime(); for (int f = 0; f < 3000; f++) { s.clear(); for (int i = 0; i < 80; i++) s.add(1000 + q.nextInt(600), 3000 + q.nextInt(600)); sink += s.has(1, 1) ? 1 : 0; } t[k] = System.nanoTime() - x; }
        System.out.println("scenario=rebuild_80_chunks ns_per_frame=" + (median(t) / 3000.0));
    }
    static long scen(int vc, int[][] w, int n, Random r) {
        Impl s = new Impl(); for (int i = 0; i < vc; i++) s.add(1000 + r.nextInt(600), 3000 + r.nextInt(600));
        long t = System.nanoTime(); int c = 0;
        for (int i = 0; i < n; i++) { int[] q = w[i & 4095]; if (s.emptyWindow(q[0], q[1], q[2], q[3])) c++; }
        sink += c; return System.nanoTime() - t;
    }
}

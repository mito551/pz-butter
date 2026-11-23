import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(1);
        int N = 4096; float[][] b = new float[N][];
        for (int i = 0; i < N; i++) b[i] = new float[] {r.nextInt(6000) - 2500, r.nextInt(4000) - 1500, 100 + r.nextInt(300), 50 + r.nextInt(200)};
        double[][] ds = {new double[64], new double[400]};
        for (double[] d : ds) for (int i = 0; i < d.length; i++) d[i] = r.nextInt(100000);
        for (int w = 0; w < 6; w++) { rect(b, 2000000); plan(ds[0], 4, 20000); plan(ds[1], 12, 5000); }
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = rect(b, 3000000);
        System.out.println("scenario=keepRect ns_per_call=" + (median(t) / 3000000.0));
        for (int s = 0; s < 2; s++) { int n = s == 0 ? 4 : 12; for (int k = 0; k < 7; k++) t[k] = plan(ds[s], n, 40000);
            System.out.println("scenario=planNearest_" + ds[s].length + "_pick" + n + " ns_per_call=" + (median(t) / 40000.0)); }
    }
    static long rect(float[][] b, int n) { long t = System.nanoTime(); int s = 0; for (int i = 0; i < n; i++) { float[] x = b[i & 4095]; if (Impl.keepRect(x[0], x[1], x[2], x[3], 1920, 1080, 1.5f, 0.5f)) s++; } sink += s; return System.nanoTime() - t; }
    static long plan(double[] d, int n, int reps) { long t = System.nanoTime(); int s = 0; for (int i = 0; i < reps; i++) s += Impl.planNearest(d, n)[0]; sink += s; return System.nanoTime() - t; }
}

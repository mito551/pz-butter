import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        int N = 1 << 16; Random r = new Random(3);
        float[][] f = new float[7][N]; float[] rad = new float[N];
        for (int i = 0; i < N; i++) { f[0][i] = r.nextFloat() * 300; f[1][i] = r.nextFloat() * 300; f[2][i] = r.nextFloat() * 300; f[3][i] = r.nextFloat() * 300; f[4][i] = f[2][i] + r.nextFloat() * 40 - 20; f[5][i] = f[3][i] + r.nextFloat() * 40 - 20; rad[i] = Impl.vehicleRadius(1.6f + r.nextFloat(), 4f + r.nextFloat() * 2, r.nextFloat() - .5f, r.nextFloat() - .5f); }
        int reps = 3000; int calls = N * 30;
        for (int w = 0; w < 4; w++) { cull(f, rad, N, 40); radius(r); }
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = cull(f, rad, N, 30);
        System.out.println("scenario=circle_vs_random_segments ns_per_call=" + (median(t) / (double) calls));
        for (int k = 0; k < 7; k++) t[k] = radius(r);
        System.out.println("scenario=vehicle_radius ns_per_call=" + (median(t) / 2_000_000.0));
    }
    static long cull(float[][] f, float[] rad, int N, int passes) { long t = System.nanoTime(); int c = 0; for (int p = 0; p < passes; p++) for (int i = 0; i < N; i++) if (Impl.circleMissesSegment(f[0][i], f[1][i], rad[i], f[2][i], f[3][i], f[4][i], f[5][i])) c++; sink += c; return System.nanoTime() - t; }
    static long radius(Random r) { float[] v = {1.7f, 4.4f, .1f, -.2f}; long t = System.nanoTime(); float s = 0; for (int i = 0; i < 2_000_000; i++) s += Impl.vehicleRadius(v[0] + (i & 3), v[1], v[2], v[3]); sink += (int) s; return System.nanoTime() - t; }
}

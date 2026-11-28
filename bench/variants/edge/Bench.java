import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        int N = 1 << 16; Random r = new Random(3);
        float[][] f = new float[8][N];
        for (int i = 0; i < N; i++) { f[0][i] = r.nextInt(12000); f[1][i] = r.nextInt(12000); f[2][i] = f[0][i] + 8; f[3][i] = f[1][i]; float s = r.nextBoolean() ? 30 : 4000; for (int k = 4; k < 8; k++) f[k][i] = f[k % 2][i] + (r.nextFloat() - .5f) * s; }
        for (int w = 0; w < 10; w++) run(f, N, 40);
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = run(f, N, 200);
        System.out.println("scenario=edge_boxes ns_per_call=" + (median(t) / (200.0 * N)));
    }
    static long run(float[][] f, int N, int passes) {
        long t = System.nanoTime(); int c = 0;
        for (int p = 0; p < passes; p++) for (int i = 0; i < N; i++) if (Impl.edgeOutside(f[0][i], f[1][i], f[2][i], f[3][i], f[4][i], f[5][i], f[6][i], f[7][i])) c++;
        sink += c; return System.nanoTime() - t;
    }
}

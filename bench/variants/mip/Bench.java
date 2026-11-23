import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        Random r = new Random(1);
        int sw = 2048, sh = 2048, dw = 1024, dh = 1024;
        byte[] src = new byte[sw * sh * 4]; r.nextBytes(src);
        for (int i = 3; i < src.length; i += 4) if (r.nextInt(4) == 0) src[i] = 0;
        byte[] dst = new byte[dw * dh * 4];
        for (int w = 0; w < 4; w++) { Impl.scaleAverage(src, sw, sh, dst, dw, dh); Impl.scaleMaxAlpha(src, sw, sh, dst, dw, dh, false); }
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) { long s = System.nanoTime(); for (int i = 0; i < 6; i++) Impl.scaleAverage(src, sw, sh, dst, dw, dh); t[k] = System.nanoTime() - s; sink += dst[9]; }
        System.out.println("scenario=average_2048 ms_per_level=" + (median(t) / 6.0 / 1e6));
        for (int k = 0; k < 7; k++) { long s = System.nanoTime(); for (int i = 0; i < 6; i++) Impl.scaleMaxAlpha(src, sw, sh, dst, dw, dh, false); t[k] = System.nanoTime() - s; sink += dst[9]; }
        System.out.println("scenario=maxalpha_2048 ms_per_level=" + (median(t) / 6.0 / 1e6));
        int w2 = 61, h2 = 33; byte[] s2 = new byte[w2 * h2 * 4]; r.nextBytes(s2); byte[] d2 = new byte[30 * 16 * 4];
        for (int k = 0; k < 7; k++) { long s = System.nanoTime(); for (int i = 0; i < 20000; i++) Impl.scaleAverage(s2, w2, h2, d2, 30, 16); t[k] = System.nanoTime() - s; sink += d2[3]; }
        System.out.println("scenario=average_small_odd us_per_level=" + (median(t) / 20000.0 / 1e3));
    }
}

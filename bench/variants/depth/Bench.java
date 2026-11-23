import java.nio.ByteBuffer;
import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        int pw = 2048, ph = 1024; Random r = new Random(1);
        byte[] page = new byte[pw * ph * 4]; r.nextBytes(page);
        for (int i = 3; i < page.length; i += 4) if (r.nextInt(4) == 0) page[i] = 0;
        ByteBuffer direct = ByteBuffer.allocateDirect(page.length).put(page); direct.rewind();
        float[] out = new float[128 * 128];
        for (int w = 0; w < 6; w++) run(direct, pw, out, 200);
        long[] t = new long[7];
        for (int k = 0; k < 7; k++) t[k] = run(direct, pw, out, 800);
        System.out.println("scenario=tile_128x128_direct us_per_tile=" + (median(t) / 800.0 / 1000.0));
        float[] small = new float[64 * 128];
        for (int w = 0; w < 6; w++) run2(direct, pw, small, 400);
        for (int k = 0; k < 7; k++) t[k] = run2(direct, pw, small, 1600);
        System.out.println("scenario=tile_64x128_direct us_per_tile=" + (median(t) / 1600.0 / 1000.0));
    }
    static long run(ByteBuffer b, int pw, float[] out, int tiles) { long t = System.nanoTime(); int c = 0; for (int i = 0; i < tiles; i++) if (Impl.depthTile(b, pw * 4, (i % 16) * 128, ((i / 16) % 8) * 128, 128, 128, out)) c++; sink += c + (int) out[5]; return System.nanoTime() - t; }
    static long run2(ByteBuffer b, int pw, float[] out, int tiles) { long t = System.nanoTime(); int c = 0; for (int i = 0; i < tiles; i++) if (Impl.depthTile(b, pw * 4, (i % 32) * 64, ((i / 32) % 8) * 128, 64, 128, out)) c++; sink += c + (int) out[5]; return System.nanoTime() - t; }
}

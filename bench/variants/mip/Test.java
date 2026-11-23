import java.util.*;
public class Test {
    static int px(byte[] a, int w, int h, int x, int y, int c) { x = Math.max(0, Math.min(w - 1, x)); y = Math.max(0, Math.min(h - 1, y)); return a[(x + y * w) * 4 + c] & 255; }
    static void refAvg(byte[] s, int sw, int sh, byte[] d, int dw, int dh) {
        for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) {
            int[] res = new int[4]; for (int c = 0; c < 4; c++) res[c] = px(s, sw, sh, 2 * x, 2 * y, c);
            int cnt = 1;
            for (int[] o : new int[][] {{1, 0}, {0, 1}, {1, 1}}) { int xx = 2 * x + o[0], yy = 2 * y + o[1]; if (xx < sw && yy < sh) { for (int c = 0; c < 4; c++) res[c] += s[(xx + yy * sw) * 4 + c] & 255; cnt++; } }
            for (int c = 0; c < 4; c++) d[(x + y * dw) * 4 + c] = (byte) (res[c] / cnt);
        }
    }
    static void refMax(byte[] s, int sw, int sh, byte[] d, int dw, int dh, boolean preserve) {
        for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) {
            int[] res = new int[4]; int cnt = 0;
            if (preserve || px(s, sw, sh, 2 * x, 2 * y, 3) > 0) { for (int c = 0; c < 4; c++) res[c] = px(s, sw, sh, 2 * x, 2 * y, c); cnt = 1; }
            for (int[] o : new int[][] {{1, 0}, {0, 1}, {1, 1}}) { int xx = 2 * x + o[0], yy = 2 * y + o[1]; if (xx < sw && yy < sh && (s[(xx + yy * sw) * 4 + 3] & 255) > 0) { for (int c = 0; c < 4; c++) res[c] += s[(xx + yy * sw) * 4 + c] & 255; cnt++; } }
            if (cnt > 0) for (int c = 0; c < 4; c++) res[c] /= cnt;
            for (int c = 0; c < 4; c++) d[(x + y * dw) * 4 + c] = (byte) res[c];
        }
    }
    public static void main(String[] args) {
        Random r = new Random(12); int n = 0;
        for (int w : new int[] {1, 2, 3, 5, 8, 17, 32, 33, 64}) for (int h : new int[] {1, 2, 4, 7, 16, 31, 64}) for (boolean holes : new boolean[] {false, true}) for (boolean preserve : new boolean[] {false, true}) {
            byte[] s = new byte[w * h * 4]; r.nextBytes(s);
            if (holes) for (int i = 3; i < s.length; i += 4) if (r.nextInt(3) == 0) s[i] = 0;
            int dw = Math.max(1, w >> 1), dh = Math.max(1, h >> 1);
            byte[] want = new byte[dw * dh * 4], got = new byte[dw * dh * 4];
            refAvg(s, w, h, want, dw, dh); Impl.scaleAverage(s, w, h, got, dw, dh);
            if (!Arrays.equals(want, got)) throw new AssertionError("average " + w + "x" + h);
            Arrays.fill(want, (byte) 9); Arrays.fill(got, (byte) 9);
            refMax(s, w, h, want, dw, dh, preserve); Impl.scaleMaxAlpha(s, w, h, got, dw, dh, preserve);
            if (!Arrays.equals(want, got)) throw new AssertionError("max alpha " + w + "x" + h + " holes " + holes + " preserve " + preserve);
            n++;
        }
        System.out.println("mip tests ok: " + n);
    }
}

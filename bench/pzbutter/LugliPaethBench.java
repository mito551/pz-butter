package pzbutter;

import java.util.Arrays;
import java.util.Random;

/**
 * Plan 41 B1: pngPaethFast's paeth4 against Lugli's Tuning.unfilterPaeth, rows of 1024 and 4096 px at bpp 4, 3, 1,
 * same random input for both sides. bpp 4 is where our rewrite claims the row (BootRewrites.paeth only fires at
 * bytesPerPixel==4); at bpp 3/1 our side is the stock PNGDecoder.unfilterPaeth row we leave untouched. Identical-output
 * assert first (stop and report if the sides differ), then median ns/call of 9 measured rounds after 5 warm-up rounds.
 * Run: ./bench.sh . luglipaeth
 */
public final class LugliPaethBench {
    private LugliPaethBench() {}

    interface Side { byte[] run(byte[] cur, byte[] prev, int bpp); }

    /** stock zombie.core.textures.PNGDecoder.unfilterPaeth, javap-reconstructed (private+instance in the game jar) */
    static void stockPaeth(byte[] cur, byte[] prev, int bpp) {
        int i = 1;
        while (i <= bpp) { cur[i] += prev[i]; i++; }
        while (i < cur.length) {
            int a = cur[i - bpp] & 255, b = prev[i] & 255, c = prev[i - bpp] & 255;
            int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
            int pred = (pa <= pb && pa <= pc) ? a : (pb <= pc) ? b : c;
            cur[i] += (byte) pred;
            i++;
        }
    }

    static final Side PZB = (cur, prev, bpp) -> {
        if (bpp == 4) { BootFast.paeth4(cur, prev, cur.length); return cur; }
        stockPaeth(cur, prev, bpp);
        return cur;
    };
    static final Side LUGLI = (cur, prev, bpp) -> { lugli.fastloading.Tuning.unfilterPaeth(cur, prev, bpp); return cur; };

    public static void main(String[] args) {
        for (int px : new int[] {1024, 4096})
            for (int bpp : new int[] {4, 3, 1}) {
                byte[] cur0 = new byte[px * bpp], prev0 = new byte[px * bpp];
                new Random(px * 31 + bpp).nextBytes(cur0);
                new Random(px * 17 + bpp).nextBytes(prev0);
                byte[] a = PZB.run(cur0.clone(), prev0.clone(), bpp), b = LUGLI.run(cur0.clone(), prev0.clone(), bpp);
                if (!Arrays.equals(a, b)) {
                    System.out.println(px + "px bpp" + bpp + ": OUTPUTS DIFFER (pzb " + Arrays.hashCode(a) + " lugli " + Arrays.hashCode(b) + ") — stopping");
                    return;
                }
                int k = px * bpp <= 4096 ? 400 : 100;
                long p = median(PZB, cur0, prev0, bpp, k), l = median(LUGLI, cur0, prev0, bpp, k);
                System.out.println(px + "px bpp" + bpp + " hash " + Arrays.hashCode(a) + ": pzb " + p + " ns, lugli " + l + " ns, lugli/pzb " + pct(l, p));
            }
    }

    static long median(Side s, byte[] cur0, byte[] prev0, int bpp, int k) {
        byte[] cur = cur0.clone(), prev = prev0.clone();
        for (int w = 0; w < 5; w++) for (int i = 0; i < k; i++) s.run(cur, prev, bpp);
        long[] ns = new long[9];
        for (int m = 0; m < 9; m++) {
            long t = System.nanoTime();
            for (int i = 0; i < k; i++) s.run(cur, prev, bpp);
            ns[m] = (System.nanoTime() - t) / k;
        }
        Arrays.sort(ns);
        return ns[4];
    }

    static String pct(long l, long p) { return String.format(java.util.Locale.ROOT, "%.3f", (double) l / p); }
}

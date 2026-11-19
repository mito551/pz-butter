package pzbutter;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** Plan 26 variant round: expandEntry over a small grid and a wide-zoom grid, median ns per entry. */
public final class RainBench {
    public static void main(String[] args) {
        int rounds = 9;
        run("6x4 grid", 1024, 6, 4, 512, 512, 1920, 1080, rounds);
        run("30x20 grid", 1024, 30, 20, 256, 256, 7680, 4320, rounds);
    }

    static void run(String label, int entries, int nx, int ny, int w, int h, int sw, int sh, int rounds) {
        int[] grid = {nx, ny, 0, 0};
        ByteBuffer b = ByteBuffer.allocate(entries * 48 * ((nx + 1) * (ny + 1) + 1));
        SplittableRandom r = new SplittableRandom(26);
        int end = 0;
        for (int i = 0; i < entries; i++) {
            float x = r.nextInt(w), y = r.nextInt(h);
            b.putFloat(end, x); b.putFloat(end + 4, y);
            b.putFloat(end + 8, x + 10); b.putFloat(end + 12, y);
            b.putFloat(end + 16, x + 10); b.putFloat(end + 20, y + 20);
            b.putFloat(end + 24, x); b.putFloat(end + 28, y + 20);
            b.putFloat(end + 32, 0.1f); b.putFloat(end + 36, 0.2f); b.putFloat(end + 40, 0.3f); b.putFloat(end + 44, 0.4f);
            end += 48;
        }
        List<Integer> sink = new ArrayList<>();
        java.util.function.IntConsumer add = sink::add;
        for (int warm = 0; warm < 3; warm++) pass(b, entries, grid, w, h, sw, sh, add, sink);
        long[] ns = new long[rounds];
        for (int round = 0; round < rounds; round++) {
            sink.clear();
            long t0 = System.nanoTime();
            pass(b, entries, grid, w, h, sw, sh, add, sink);
            ns[round] = System.nanoTime() - t0;
        }
        java.util.Arrays.sort(ns);
        System.out.printf(java.util.Locale.ROOT, "%-12s median %.1f ns/entry (%d copies)%n",
            label, ns[rounds / 2] / (double) entries, sink.size());
    }

    static void pass(ByteBuffer b, int entries, int[] grid, int w, int h, int sw, int sh,
                     java.util.function.IntConsumer add, List<Integer> sink) {
        int write = entries * 48;
        for (int i = 0; i < entries; i++) write = RainTiles.expandEntry(b, i * 48, write, grid, w, h, sw, sh, add);
    }
}

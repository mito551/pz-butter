package pzbutter;


import java.nio.file.Files;
import java.nio.file.Path;
import java.util.SplittableRandom;

/**
 * VpMemo benchmark (Plan 30): 74 packs x 40 paths (95 % of the paths exist, 5 % never do), two threads, 400,000 lookup calls each.
 * A miss runs the stand-in for the original (absolute + normalise) and calls store, as the advice does. Total ms for both threads,
 * median of 7 after 2 warm-up runs. Prints a checksum of the answers (hit or stand-in result), which must not change between versions.
 * Run: tools/build_jar.sh bench
 */
final class VpMemoBench {
    static Path[] paths;

    public static void main(String[] args) throws Exception {
        Path base = Path.of("/tmp/memobench-tree");   // fixed, so the checksum is comparable between runs and versions
        paths = new Path[74 * 40];
        for (int p = 0; p < 74; p++) {
            Path dir = Files.createDirectories(base.resolve("pack" + p));
            for (int i = 0; i < 40; i++) {
                Path f = dir.resolve("m" + i + ".bin");
                if (i % 20 != 19 && !Files.exists(f)) Files.writeString(f, "x");   // 1 in 20 does not exist: 5 %
                paths[p * 40 + i] = f;
            }
        }
        for (Path f : paths) if (Files.exists(f)) VpPatches.Memo.store(f, f.toAbsolutePath().normalize());   // the memo already holds the existing ones
        double[] ms = new double[7];
        long sum = 0;
        for (int run = -2; run < 7; run++) {
            long[] h = new long[2];
            Thread[] t = new Thread[2];
            long t0 = System.nanoTime();
            for (int k = 0; k < 2; k++) {
                final int id = k;
                t[k] = new Thread(() -> {
                    SplittableRandom rnd = new SplittableRandom(7 + id);
                    long acc = 0;
                    for (int i = 0; i < 400_000; i++) {
                        Path p = paths[rnd.nextInt(paths.length)];
                        Path r = VpPatches.Memo.lookup(p);
                        if (r == null) { r = p.toAbsolutePath().normalize(); VpPatches.Memo.store(p, r); }
                        acc += r.hashCode();
                    }
                    h[id] = acc;
                });
                t[k].start();
            }
            for (Thread x : t) x.join();
            long dt = System.nanoTime() - t0;
            if (run >= 0) ms[run] = dt / 1e6;
            sum = h[0] + h[1];
        }
        java.util.Arrays.sort(ms);
        System.out.printf("memo 74 x 40 paths, 2 threads x 400k calls: %8.1f ms (min %.1f, max %.1f)%n", ms[3], ms[0], ms[6]);
        System.out.println("memo checksum: " + sum + " differ: " + VpPatches.Memo.differ());
    }
}

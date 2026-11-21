package pzbutter;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * BootDirs benchmark (Plan 30): a synthetic tree of 376 roots x 40 folders x 6 files, cached in /tmp/pzbd-bench-tree.
 * (a) wall ms to build the table with 4 threads (start + awaitAll), median of 5 after one warm-up;
 * (b) ns per query over 100,000 mixed queries (list 20 %, isDir 40 %, uri 40 %) on a finished table, one thread,
 *     median of 7 after 3 warm-up passes. Prints a checksum of every answer, which must not change between versions.
 * Run: tools/bench-bootdirs.sh [repo dir whose src/ is measured]
 */
public final class BootDirsBench {
    private BootDirsBench() {}

    public static void main(String[] args) throws Exception {
        File base = new File("/tmp/pzbd-bench-tree");
        File mark = new File(base, ".done");
        if (!mark.exists()) {
            for (int r = 0; r < 376; r++)
                for (int i = 0; i < 8; i++)
                    for (int j = -1; j < 4; j++) {
                        File d = j < 0 ? new File(base, "mods/m" + r + "/f" + i) : new File(base, "mods/m" + r + "/f" + i + "/g" + j);
                        d.mkdirs();
                        for (int k = 0; k < 6; k++) java.nio.file.Files.writeString(new File(d, "file" + k + ".lua").toPath(), "x");
                    }
            java.nio.file.Files.writeString(mark.toPath(), "ok");
        }
        List<File> roots = new ArrayList<>();
        for (int r = 0; r < 376; r++) roots.add(new File(base, "mods/m" + r));
        BootDirs.guard.on = true;
        double[] build = new double[5];
        for (int r = -1; r < 5; r++) {
            long t0 = System.nanoTime();
            BootDirs.start(roots, 4);
            if (!BootDirs.awaitAll(120_000)) throw new IllegalStateException("walk did not finish");
            long dt = System.nanoTime() - t0;
            if (r >= 0) build[r] = dt / 1e6;
            if (r < 4) BootDirs.end(null);
        }
        List<File> dirs = new ArrayList<>(), all = new ArrayList<>();
        for (File root : roots) collect(root, dirs, all);
        SplittableRandom rnd = new SplittableRandom(1);
        int n = 100_000;
        int[] kind = new int[n];
        File[] q = new File[n];
        String[] paths = new String[n];
        for (int i = 0; i < n; i++) {
            int x = rnd.nextInt(10);
            kind[i] = x < 2 ? 0 : x < 6 ? 1 : 2;
            q[i] = kind[i] == 0 ? dirs.get(rnd.nextInt(dirs.size())) : all.get(rnd.nextInt(all.size()));
            paths[i] = q[i].getAbsolutePath();
        }
        double[] ns = new double[7];
        long sum = 0;
        for (int pass = -3; pass < 7; pass++) {
            long t0 = System.nanoTime();
            long h = 0;
            for (int i = 0; i < n; i++) {
                switch (kind[i]) {
                    case 0 -> { String[] l = BootDirs.list(q[i]); h = h * 31 + (l == null ? -1 : l.length) + (l == null || l.length == 0 ? 0 : l[0].hashCode()); }
                    case 1 -> h = h * 31 + BootDirs.isDir(paths[i]);
                    default -> { String u = BootDirs.uri(paths[i]); h = h * 31 + (u == null ? -1 : u.hashCode()); }
                }
            }
            long dt = System.nanoTime() - t0;
            if (pass >= 0) ns[pass] = dt / (double) n;
            sum = h;
        }
        BootDirs.end(null);
        Arrays.sort(build);
        Arrays.sort(ns);
        System.out.printf("bootdirs (a) build, 4 threads:   %8.1f ms (min %.1f, max %.1f)%n", build[2], build[0], build[4]);
        System.out.printf("bootdirs (b) 100k mixed queries: %8.1f ns/query (min %.1f, max %.1f)%n", ns[3], ns[0], ns[6]);
        System.out.println("bootdirs checksum: " + sum);
    }

    private static void collect(File d, List<File> dirs, List<File> all) {
        dirs.add(d);
        all.add(d);
        File[] kids = d.listFiles();
        if (kids == null) return;
        Arrays.sort(kids);
        for (File k : kids) { if (k.isDirectory()) collect(k, dirs, all); else all.add(k); }
    }
}

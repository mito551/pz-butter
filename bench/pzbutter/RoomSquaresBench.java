package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.IsoGridSquare;

/**
 * Plan 32 roomSquareIndex benchmark: RoomSquares against a plain ArrayList (stock). Median of 7 runs after 3 warm-up runs, ms per scenario.
 * (a) add all squares through addSquare's pattern (contains, then add) for rooms of 16, 256 and 4096, then a refreshSquares-style clear and re-add;
 * (b) 200,000 mixed hit/miss contains on a full room; (c) the unload pattern: remove every square in random order.
 * Each scenario prints a checksum that must be the same for both lists. Run: ./bench.sh . roomsquares
 */
public final class RoomSquaresBench {
    private RoomSquaresBench() {}

    static sun.misc.Unsafe unsafe() throws Exception {
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    static IsoGridSquare sq() throws Exception { return (IsoGridSquare) unsafe().allocateInstance(IsoGridSquare.class); }

    interface Scenario { long run(ArrayList<IsoGridSquare> list, List<IsoGridSquare> pool, List<IsoGridSquare> other, int[] order) ; }

    public static void main(String[] args) throws Exception {
        RoomSquares.guard.on = true;
        int[] sizes = {16, 256, 4096};
        for (int size : sizes) {
            List<IsoGridSquare> pool = new ArrayList<>(), other = new ArrayList<>();
            for (int i = 0; i < size; i++) { pool.add(sq()); other.add(sq()); }
            int[] order = new int[size];
            for (int i = 0; i < size; i++) order[i] = i;
            Random r = new Random(size);
            for (int i = size - 1; i > 0; i--) { int j = r.nextInt(i + 1); int t = order[i]; order[i] = order[j]; order[j] = t; }
            report("a add+refresh size " + size, size, pool, other, order, (l, p, o, ord) -> {
                long sum = 0;
                for (int rep = 0; rep < 2; rep++) {
                    for (IsoGridSquare s : p) if (!l.contains(s)) { l.add(s); sum++; }
                    l.clear();
                }
                for (IsoGridSquare s : p) if (!l.contains(s)) { l.add(s); sum++; }
                return sum + l.size();
            });
            report("b contains hit/miss size " + size, size, pool, other, order, (l, p, o, ord) -> {
                l.addAll(p);
                long sum = 0;
                for (int i = 0; i < 200_000; i++) sum += (i & 1) == 0 ? (l.contains(p.get(ord[i % ord.length])) ? 1 : 0) : (l.contains(o.get(ord[i % ord.length])) ? 1 : 0);
                return sum;
            });
            report("c unload remove size " + size, size, pool, other, order, (l, p, o, ord) -> {
                l.addAll(p);
                long sum = 0;
                for (int i : ord) sum += l.remove(p.get(i)) ? 1 : 0;
                return sum + l.size();
            });
        }
    }

    static void report(String name, int size, List<IsoGridSquare> pool, List<IsoGridSquare> other, int[] order, Scenario sc) {
        long[] sums = new long[2];
        double[] med = new double[2];
        for (int k = 0; k < 2; k++) {
            double[] ms = new double[7];
            for (int run = -3; run < 7; run++) {
                ArrayList<IsoGridSquare> l = k == 0 ? new ArrayList<>() : new RoomSquares();
                long t0 = System.nanoTime();
                sums[k] = sc.run(l, pool, other, order);
                double dt = (System.nanoTime() - t0) / 1e6;
                if (run >= 0) ms[run] = dt;
            }
            Arrays.sort(ms);
            med[k] = ms[3];
        }
        System.out.printf("%-34s stock %9.3f ms   RoomSquares %9.3f ms   x%.2f   checksum %s%n", name, med[0], med[1], med[0] / med[1], sums[0] == sums[1] ? "same" : "DIFFERENT " + sums[0] + "/" + sums[1]);
    }

    private static final class Arrays { static void sort(double[] a) { java.util.Arrays.sort(a); } }
}

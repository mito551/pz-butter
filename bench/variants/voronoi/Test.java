import java.util.*;
public class Test {
    /** The definition, the slow way: nine sectors re-drawn per sample, distances sorted. */
    static double[] ref(long seed, int points, int mode, double scale, int cx, int cy) {
        double[] out = new double[1024];
        Random rnd = new Random();
        for (int i = 0; i < 32; i++) for (int j = 0; j < 32; j++) {
            double x = (double) (i + cx * 32) / scale, y = (double) (j + cy * 32) / scale;
            int fx = (int) Math.floor(x), fy = (int) Math.floor(y);
            List<Double> d = new ArrayList<>();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) {
                int sx = fx + dx, sy = fy + dy;
                rnd.setSeed((long) Impl.hash2D(seed, sx, sy));
                for (int k = 0; k < points; k++) {
                    double px = rnd.nextDouble() + (double) sx, py = rnd.nextDouble() + (double) sy;
                    d.add((x - px) * (x - px) + (y - py) * (y - py));
                }
            }
            Collections.sort(d);
            out[i + 32 * j] = mode == 0 ? d.get(0) : mode == 1 ? d.get(1) : d.get(1) - d.get(0);
        }
        return out;
    }
    public static void main(String[] a) {
        Random r = new Random(9);
        int n = 0;
        for (int mode = 0; mode < 3; mode++) for (int points : new int[] {1, 2, 3, 5, 8}) for (double scale : new double[] {0.7, 1, 3.5, 10, 64, 300}) {
            long seed = r.nextLong();
            for (int c = 0; c < 4; c++) {
                int cx = r.nextInt(80) - 20, cy = r.nextInt(80) - 20;
                double[] want = ref(seed, points, mode, scale, cx, cy), got = Impl.cellNoise(seed, points, mode, scale, cx, cy);
                if (got == null || got.length != 1024) throw new AssertionError("null/length at mode " + mode + " points " + points + " scale " + scale);
                for (int i = 0; i < 1024; i++) if (Double.doubleToLongBits(want[i]) != Double.doubleToLongBits(got[i])) throw new AssertionError("mode " + mode + " p" + points + " s" + scale + " cell " + cx + "," + cy + " i" + i + " " + want[i] + " " + got[i]);
                n++;
            }
        }
        if (Impl.cellNoise(1, 0, 0, 10, 0, 0) != null || Impl.cellNoise(1, 3, 0, 0, 0, 0) != null || Impl.cellNoise(1, 3, 0, -2, 0, 0) != null || Impl.cellNoise(1, 3, 0, Double.POSITIVE_INFINITY, 0, 0) != null) throw new AssertionError("null cases");
        if (Impl.cellNoise(1, 3, 0, 0.001, 0, 0) != null) throw new AssertionError("too many sectors");
        System.out.println("voronoi tests ok: " + n + " cells");
    }
}

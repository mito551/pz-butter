import java.util.Random;
/** Interface stub. Implement cellNoise; keep hash2D as it is. */
public class Impl {
    /** The game's HashUtil.hash2D, given: do not change. */
    static int hash2D(long seed, long x, long y) {
        long h = seed ^ (1619L * x);
        h ^= 31337L * y;
        h = h * h * h * 60493L;
        return (int) (h ^ (h >> 13));
    }

    /**
     * Zombie-density voronoi noise of one map cell: 32 x 32 samples, index i + 32 * j (x sample i, y sample j).
     * Sample (i, j) sits at x = (double)(i + cx * 32) / scale, y = (double)(j + cy * 32) / scale.
     * Sector (sx, sy) holds `points` points: rnd = new Random(); rnd.setSeed((long) hash2D(seed, sx, sy)); for each point k:
     * px = rnd.nextDouble() + (double) sx; py = rnd.nextDouble() + (double) sy (that draw order).
     * A sample sees the 3 x 3 sectors around (floor(x), floor(y)). d = (x-px)*(x-px) + (y-py)*(y-py) in double.
     * mode 0: the smallest d; mode 1: the second smallest (equal values count twice); mode 2: second smallest minus smallest.
     * Results must be bit-identical to that definition. Returns null when points <= 0, scale is not > 0 (or infinite), |x| or |y| > 1e8, or the sector range holds more than 4096 sectors.
     */
    static double[] cellNoise(long seed, int points, int mode, double scale, int cx, int cy) {
        throw new UnsupportedOperationException("not implemented");
    }
}

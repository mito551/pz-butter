package pzbutter;

/**
 * gpuPstateFeed (Plan 33 H2 Beat): GPU ms of a frame ~ a*draws + b*bakes + c, fitted online by recursive least squares on the counts
 * GlCounts already has and GpuTimer's samples (which arrive {@link GpuTimer#LAG} frames late). The counts of a frame are known at its
 * swap, so the load of the frame just issued is predicted at once and gpuPstateCtx can raise a rung before its timestamp exists.
 * Render thread writes {@link #predictedMs}; the governor thread reads it.
 */
final class GpuFeed {
    private GpuFeed() {}

    static volatile boolean on;
    static volatile double predictedMs = -1;

    /** RLS over x = {draws/1000, bakes, 1}; forgetting 0.99. */
    static final class Fit {
        final double[] w = new double[3];
        final double[][] p = new double[3][3];
        long n;
        Fit() { for (int i = 0; i < 3; i++) p[i][i] = 1e3; }

        double predict(double draws, double bakes) { return w[0] * draws / 1000 + w[1] * bakes + w[2]; }

        void add(double draws, double bakes, double ms) {
            double[] x = {draws / 1000, bakes, 1};
            double[] px = new double[3];
            double denom = 0.99;
            for (int i = 0; i < 3; i++) { for (int j = 0; j < 3; j++) px[i] += p[i][j] * x[j]; denom += x[i] * px[i]; }
            double err = ms - (w[0] * x[0] + w[1] * x[1] + w[2] * x[2]);
            for (int i = 0; i < 3; i++) w[i] += px[i] / denom * err;
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) p[i][j] = (p[i][j] - px[i] * px[j] / denom) / 0.99;
            n++;
        }
    }

    private static final int H = 8;
    private static final double[] hDraws = new double[H], hBakes = new double[H];
    private static final Fit fit = new Fit();
    private static long prevDraws, prevBakes;

    /** Render thread, at GpuTimer's frame end (frame = the number it ends). Reads the counts since the last call. */
    static void frameEnd(long frame) {
        long[] c = GlCounts.C;
        long d = c[GlCounts.DRAW_ARRAYS] + c[GlCounts.DRAW_ELEMENTS] + c[GlCounts.DRAW_OTHER], b = c[GlCounts.FBO_BIND];
        int s = (int) (frame & (H - 1));
        hDraws[s] = d - prevDraws;
        hBakes[s] = b - prevBakes;
        prevDraws = d;
        prevBakes = b;
        if (fit.n >= 30) predictedMs = Math.max(0, fit.predict(hDraws[s], hBakes[s]));
    }

    /** Render thread, when GpuTimer reads the sample of `frame`. */
    static void sample(long frame, double ms) {
        int s = (int) (frame & (H - 1));
        fit.add(hDraws[s], hBakes[s], ms);
    }

    static void reset() { predictedMs = -1; prevDraws = prevBakes = 0; }
}

package pzbutter;

/**
 * bakeBudgetPriced (Plan 33 D4 Beat 2): what a chunk level's bake costs in GPU microseconds: the sprites its last bake drew times
 * the time per sprite. That time is the average GPU time of a frame's bakes (GpuTimer) over the average sprites a baking frame
 * drew; both averages count baking frames only, so they need no frame matching. Game thread, except {@link #gpuSample}.
 */
final class BakePrice {
    private BakePrice() {}

    private static final double WEIGHT = 0.05;   // a plain mean for the first 20 samples, then about the last 20

    private static int frameSprites, pairs, frames, samples;
    private static double spritesPerFrame, spritesPerPair;
    private static volatile double msPerFrame;   // render thread writes

    private static double mean(double avg, double x, int n) { return avg + Math.max(WEIGHT, 1.0 / n) * (x - avg); }

    /** One pair's bake drew this many sprites. */
    static void baked(int sprites) {
        if (sprites <= 0) return;
        frameSprites += sprites;
        spritesPerPair = mean(spritesPerPair, sprites, ++pairs);
    }

    /** Once per game frame: closes the frame's sprite count. */
    static void frame() {
        if (frameSprites > 0) spritesPerFrame = mean(spritesPerFrame, frameSprites, ++frames);
        frameSprites = 0;
    }

    /** Render thread: the GPU time of one frame's bakes. */
    static void gpuSample(double ms) { if (ms > 0) msPerFrame = mean(msPerFrame, ms, ++samples); }

    /** The price in microseconds of a pair whose last bake drew {@code sprites} (0 or less: never, so an average pair); 0 before calibration. */
    static int cost(int sprites) {
        double ms = msPerFrame, perFrame = spritesPerFrame;
        if (ms <= 0 || perFrame <= 0) return 0;
        double us = ms * 1000 / perFrame * (sprites > 0 ? sprites : spritesPerPair);
        return (int) Math.max(1, Math.min(1_000_000, Math.round(us)));
    }

    static void reset() { frameSprites = pairs = frames = samples = 0; spritesPerFrame = spritesPerPair = msPerFrame = 0; }
}

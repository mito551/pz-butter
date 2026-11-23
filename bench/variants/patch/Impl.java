/** Puddle block patch, called once per chunk level batch (up to 64 squares) per frame per player. Game thread. */
final class Impl {
    /** The two depth functions the game's helper offers (stand-ins in this harness; the result must come from exactly these calls). */
    interface Depth {
        float square(int camX, int camY, float x, float y, float z);
        float chunk(int camChunkX, int camChunkY, int chunkWx, int chunkWy, int level);
    }

    /**
     * Fills slots 4 to 7 of the four vertices of squares 0..n-1 in block (32 floats a square, vertex v at square*32 + v*8; slots 0 to 3 are left alone).
     * For vertex v (0..3): cx = (v == 2 || v == 3) ? 1f : 0f, cy = (v == 1 || v == 2) ? 1f : 0f, then fx = cx + jsx, fy = cy + jsy (float adds, this order).
     *   slot 4 = xs[sq][v] + jx            slot 5 = ys[sq][v] + jy
     *   slot 6 = noLight ? Float.intBitsToFloat(-1) : Float.intBitsToFloat(colors[sq][v])
     *   slot 7 (only when depth is true) = d.square(camX, camY, (float) sx[sq] + fx, (float) sy[sq] + fy, (float) sz[sq]) - 1.0E-4f;
     *          when caching: that minus d.chunk(camCX, camCY, wx, wy, sz[sq]) (the chunk term is one value per square), subtracted after the 1.0E-4f.
     *   when caching and Math.floorMod(sx[sq], 8) == 0 and fx == 0.0f: slot 4 -= 2.0f and slot 5 -= 1.0f (after they were set).
     * Every slot must be bit-identical to that description (raw float bits).
     */
    static void patch(float[] block, int n, float[][] xs, float[][] ys, int[][] colors, int[] sx, int[] sy, int[] sz,
                      float jx, float jy, float jsx, float jsy, int camX, int camY, int camCX, int camCY,
                      boolean caching, boolean noLight, boolean depth, int wx, int wy, Depth d) { throw new UnsupportedOperationException(); }
}

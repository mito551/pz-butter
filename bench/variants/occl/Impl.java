/** The rendered-squares count of one chunk level pair, run on frame worker threads (one call per (chunk, level pair); a frame has up to a few hundred). */
final class Impl {
    /** The occlusion grid: cells for x in [x1, x2], y in [y1, y2], row-major (index (x - x1) + (y - y1) * (x2 - x1 + 1)). */
    record Grid(int[] cells, int x1, int y1, int x2, int y2) {}

    /** The squares of one level that are drawn: their world x and y go into xs and ys (arrays of 64); returns how many. */
    interface Source { int squares(int z, int[] xs, int[] ys); }

    /**
     * For z = z0..z1 in order, and each drawn square (x, y) of level z, from Source.squares: the square is occluded when ALL ten cell tests below hold, and it
     * is counted when it is not occluded. Returns the number counted; when cheap is true, returns 1 at the first square that is not occluded (0 if none).
     * A cell test cell(cx, cy) is: ix = cx - 3 * z - g.x1; iy = cy - 3 * z - g.y1; false when ix < 0 or iy < 0 or ix > g.x2 - g.x1 or iy > g.y2 - g.y1;
     * otherwise g.cells[ix + iy * (g.x2 - g.x1 + 1)] > z. The ten (cx, cy) are (x - dx, y - dy) for (dx, dy) in:
     * (0,0) (1,1) (2,2) (3,3) (1,0) (0,1) (2,1) (1,2) (3,2) (2,3).
     */
    static int count(Grid g, boolean cheap, int z0, int z1, Source src) { throw new UnsupportedOperationException(); }
}

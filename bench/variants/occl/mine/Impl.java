final class Impl {
    record Grid(int[] cells, int x1, int y1, int x2, int y2) {}
    interface Source { int squares(int z, int[] xs, int[] ys); }

    /** The stock FBORenderOcclusion.isOccluded(x, y, z) on a local test value (stock writes it into a field first): ten grid cells must all be above z. */
    static boolean occluded(Grid g, int x, int y, int z) {
        return cell(g, x, y, z) && cell(g, x - 1, y - 1, z) && cell(g, x - 2, y - 2, z) && cell(g, x - 3, y - 3, z) && cell(g, x - 1, y, z)
            && cell(g, x, y - 1, z) && cell(g, x - 2, y - 1, z) && cell(g, x - 1, y - 2, z) && cell(g, x - 3, y - 2, z) && cell(g, x - 2, y - 3, z);
    }

    private static boolean cell(Grid g, int x, int y, int z) {
        int ix = x - z * 3 - g.x1, iy = y - z * 3 - g.y1;
        if (ix < 0 || iy < 0 || ix > g.x2 - g.x1 || iy > g.y2 - g.y1) return false;
        return g.cells[ix + iy * (g.x2 - g.x1 + 1)] > z;
    }

    /** The stock calculateRenderedSquaresCount over levels z0..z1; cheap (the debug option) answers 1 at the first square that is drawn. */
    static int count(Grid g, boolean cheap, int z0, int z1, Source src) {
        int[] xs = new int[64], ys = new int[64];
        int n = 0;
        for (int z = z0; z <= z1; z++) {
            int m = src.squares(z, xs, ys);
            for (int i = 0; i < m; i++) {
                if (occluded(g, xs[i], ys[i], z)) continue;
                if (cheap) return 1;
                n++;
            }
        }
        return n;
    }

}

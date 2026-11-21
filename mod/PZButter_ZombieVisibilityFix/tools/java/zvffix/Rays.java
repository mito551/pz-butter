package zvffix;

/**
 * Ports of the mod's pure ray walks: lines 800-880 (lineClearSubtile), 885-917
 * (lineClearHardMode) and 279-343 (calculateStairBounds). Tile and stair lookups go
 * through interfaces; this class never touches the game.
 */
public final class Rays {
    private Rays() {}

    public static final int WALL_NORTH = 1, WALL_WEST = 2, WALL_BOTH = 3, SOLID = 4;

    public interface TileSource {
        /** -1 = no square (Lua's nil); else the 0..4 flags. */
        int flags(int x, int y, int z, long key);
    }

    public interface StairAt {
        /** The square at (x, y) on the scanned level exists and has the same stair kind. */
        boolean same(int x, int y);
    }

    /**
     * Port of lines 800-880. Returns NaN where the Lua returns nothing (raytrace clear),
     * else the fraction along the ray where it is blocked.
     */
    public static double subtile(double x1, double y1, double x2, double y2, int z, TileSource t) {
        int x = (int) Math.floor(x1), y = (int) Math.floor(y1);
        int tx = (int) Math.floor(x2), ty = (int) Math.floor(y2);

        int n = (tx > x ? tx - x : x - tx) + (ty > y ? ty - y : y - ty);

        if (n == 0) return Double.NaN; // same tile

        long key = Num.key(x, y, z);
        int cur = t.flags(x, y, z, key);

        if (cur == -1 || cur == SOLID) return 0; // inside a solid tile or tree

        double dx = x2 - x1, dy = y2 - y1;
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1;
        boolean px = sx > 0, py = sy > 0;

        double tdx = dx != 0 ? 1 / (dx < 0 ? -dx : dx) : Double.POSITIVE_INFINITY; // abs(dx)
        double tdy = dy != 0 ? 1 / (dy < 0 ? -dy : dy) : Double.POSITIVE_INFINITY; // abs(dy)
        double tmx = x != tx ? (px ? x + 1 - x1 : x1 - x) * tdx : Double.POSITIVE_INFINITY;
        double tmy = y != ty ? (py ? y + 1 - y1 : y1 - y) * tdy : Double.POSITIVE_INFINITY;

        // faster than decoding and reencoding
        long keyStepX = (long) sx * 0x20000000L, keyStepY = (long) sy * 0x40L;

        for (int i = n; i >= 1; i--) {
            if (tmx < tmy) {
                long nkey = key + keyStepX;
                int v = t.flags(x + sx, y, z, nkey);

                if (v == -1) return tmx; // tile is invalid for some reason

                int c = px ? v : cur;

                if (c == WALL_WEST || c == WALL_BOTH) return tmx;

                if (v == SOLID && i != 1) return tmx;

                x += sx; key = nkey; cur = v; tmx += tdx;

                if (x == tx) tmx = Double.POSITIVE_INFINITY; // target x is reached
            } else {
                long nkey = key + keyStepY;
                int v = t.flags(x, y + sy, z, nkey);

                if (v == -1) return tmy; // tile is invalid for some reason

                int c = py ? v : cur;

                if (c == WALL_NORTH || c == WALL_BOTH) return tmy;

                if (v == SOLID && i != 1) return tmy;

                y += sy; key = nkey; cur = v; tmy += tdy;

                if (y == ty) tmy = Double.POSITIVE_INFINITY; // target y is reached
            }
        }

        return Double.NaN; // raytrace is clear :)
    }

    /**
     * Port of lines 885-917 with fn = subtile; "truthy" means a non-NaN fraction.
     * Returns the blocked-ness of the widened two-ray test.
     */
    public static boolean hardMode(double x1, double y1, double x2, double y2, int z,
                                   double dx, double dy, double distSq, TileSource t) {
        if (distSq < 0.25) return !Double.isNaN(subtile(x1, y1, x2, y2, z, t));

        int tx = (int) Math.floor(x2), ty = (int) Math.floor(y2);
        double cx = tx + 0.5 - x1, cy = ty + 0.5 - y1;
        double cSq = cx * cx + cy * cy;
        double minX = tx + 0.001, maxX = tx + 0.999;
        double minY = ty + 0.001, maxY = ty + 0.999;

        // zombies are assumed to be 0.4 tiles wide for this
        double k = 0.2 * Math.pow(distSq, -0.5);

        while (true) {
            double rx = dx - k * dy, ry = dy + k * dx;
            double u = rx * cx + ry * cy;
            u = u > 0.05 ? cSq / u : 1;
            double ex = x1 + u * rx, ey = y1 + u * ry;
            ex = ex < minX ? minX : (ex > maxX ? maxX : ex);
            ey = ey < minY ? minY : (ey > maxY ? maxY : ey);

            if (!Double.isNaN(subtile(x1, y1, ex, ey, z, t))) return true;

            if (k < 0) return false;

            k = -k;
        }
    }

    /**
     * Port of lines 279-343. kind 0..5 = STAIRS_TN, MN, BN (run along x), TW, MW, BW (along y);
     * out8 receives the eight returned values in order. The scans stop after 32 tiles each way.
     */
    public static void stairBounds(int kind, int x, int y, StairAt s, int[] out8) {
        int left, right;

        if (kind <= 2) {
            left = x - 1;
            for (int i = left; i >= x - 32; i--) {
                left = i;
                if (!s.same(i, y)) break;
            }

            right = x + 1;
            for (int i = right; i <= x + 32; i++) {
                right = i;
                if (!s.same(i, y)) break;
            }

            switch (kind) {
                case 0 -> { // TN
                    out8[0] = left; out8[1] = y - 2; out8[2] = right + 1; out8[3] = y + 1;
                    out8[4] = left + 1; out8[5] = y; out8[6] = right; out8[7] = y + 3;
                }
                case 1 -> { // MN
                    out8[0] = left; out8[1] = y - 3; out8[2] = right + 1; out8[3] = y;
                    out8[4] = left + 1; out8[5] = y - 1; out8[6] = right; out8[7] = y + 2;
                }
                default -> { // BN
                    out8[0] = left; out8[1] = y - 3; out8[2] = right + 1; out8[3] = y - 2;
                    out8[4] = left + 1; out8[5] = y - 2; out8[6] = right; out8[7] = y + 1;
                }
            }
        } else {
            left = y - 1;
            for (int i = left; i >= y - 32; i--) {
                left = i;
                if (!s.same(x, i)) break;
            }

            right = y + 1;
            for (int i = right; i <= y + 32; i++) {
                right = i;
                if (!s.same(x, i)) break;
            }

            switch (kind) {
                case 3 -> { // TW
                    out8[0] = x - 2; out8[1] = left; out8[2] = x + 1; out8[3] = right + 1;
                    out8[4] = x; out8[5] = left + 1; out8[6] = x + 3; out8[7] = right;
                }
                case 4 -> { // MW
                    out8[0] = x - 3; out8[1] = left; out8[2] = x; out8[3] = right + 1;
                    out8[4] = x - 1; out8[5] = left + 1; out8[6] = x + 2; out8[7] = right;
                }
                default -> { // BW
                    out8[0] = x - 3; out8[1] = left; out8[2] = x - 2; out8[3] = right + 1;
                    out8[4] = x - 2; out8[5] = left + 1; out8[6] = x + 1; out8[7] = right;
                }
            }
        }
    }
}

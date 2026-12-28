package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;

/**
 * carSearchFast (a server keeps its pieces elsewhere and goes the game's way): a driving car asks for each of the 64 or more squares around it by its coordinates, at every update, to find what it hits: 1 % of
 * the game thread in a drive, more than half of it for the lookup. Squares side by side lie in the same map piece, so the piece is looked up once
 * and asked for its squares. The same squares in the same order; the piece is forgotten between two searches.
 */
public final class CarSearch {
    private CarSearch() {}

    public static final Guard guard = Guard.auto("carSearchFast");
    static { WorldExit.join("carSearchFast", CarSearch::begin); }
    /** 2x2 parity-indexed chunk level cache: an 8x8 search box straddles at most 4 chunks, all mapping to distinct slots. */
    private static final IsoGridSquare[][] levels = new IsoGridSquare[4][];
    private static final int[] wx = new int[4], wy = new int[4],
        wz = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};

    /** BaseVehicle.breakingObjects starts. Public (both): the rewritten class calls them. */
    public static void begin() {
        wz[0] = wz[1] = wz[2] = wz[3] = Integer.MIN_VALUE;
        levels[0] = levels[1] = levels[2] = levels[3] = null;
    }

    /** IsoCell.getGridSquare(double, double, double). */
    public static IsoGridSquare at(IsoCell cell, double x, double y, double z) {
        if (!guard.on) return cell.getGridSquare(x, y, z);
        int tx = PZMath.fastfloor(x), ty = PZMath.fastfloor(y), tz = PZMath.fastfloor(z);
        int cx = tx >> 3, cy = ty >> 3;
        int s = ((cx & 1) << 1) | (cy & 1);
        IsoGridSquare[] l;
        if (((cx ^ wx[s]) | (cy ^ wy[s]) | (tz ^ wz[s])) == 0) {
            l = levels[s];
        } else {
            try {
                Threads.assertMain("carSearchFast");
                l = find(cell, tx, ty, tz);
            } catch (Throwable t) { guard.fail(t); wz[s] = Integer.MIN_VALUE; return cell.getGridSquare(x, y, z); }
            wx[s] = cx; wy[s] = cy; wz[s] = tz;
            levels[s] = l;
        }
        return l == null ? null : l[(ty & 7) << 3 | tx & 7];
    }

    private static IsoGridSquare[] find(IsoCell cell, int tx, int ty, int tz) {
        IsoChunkMap[] maps = cell.chunkMap;
        for (int n = 0, np = IsoPlayer.numPlayers; n < np; n++) {
            IsoChunkMap m = maps[n];
            if (m.ignore) continue;
            IsoChunk c = m.getChunkForGridSquare(tx, ty);
            if (c == null || !c.loaded) continue;   // the players' maps share one object per piece
            if (tz < c.minLevel || tz > c.maxLevel) return null;
            int i = c.squaresIndexOfLevel(tz);
            IsoGridSquare[][] sq = c.squares;
            return Integer.compareUnsigned(i, sq.length) >= 0 ? null : sq[i];
        }
        return null;
    }

    /** A class of its own: the fields above load IsoGridSquare, and a class that loads while another is rewritten never gets its own rewrites. */
    static final class Weave {
        static byte[] rewrite(byte[] bytes, ClassLoader loader) {
            ClassDesc self = ClassDesc.of("pzbutter.CarSearch"), d = ConstantDescs.CD_double;
            return Edit.in(bytes, loader, "zombie/vehicles/BaseVehicle", "breakingObjects", Edit.start(b -> b.invokestatic(self, "begin", ConstantDescs.MTD_void)),
                Edit.at(1, Edit.call("zombie/iso/IsoCell", "getGridSquare", null), (b, e, n) -> b.invokestatic(self, "at",
                    MethodTypeDesc.of(ClassDesc.of("zombie.iso.IsoGridSquare"), ClassDesc.of("zombie.iso.IsoCell"), d, d, d))));
        }
    }
}

package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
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
    /** The squares of one map piece on one level, 8 x 8; null when the piece or the level is not there. */
    private static IsoGridSquare[] level;
    private static int wx, wy, wz;
    private static boolean known;

    /** BaseVehicle.breakingObjects starts. Public (both): the rewritten class calls them. */
    public static void begin() { known = false; level = null; }

    /** IsoCell.getGridSquare(double, double, double). */
    public static IsoGridSquare at(IsoCell cell, double x, double y, double z) {
        if (!guard.on) return cell.getGridSquare(x, y, z);
        int tx = PZMath.fastfloor(x), ty = PZMath.fastfloor(y), tz = PZMath.fastfloor(z);
        if (!known || tx >> 3 != wx || ty >> 3 != wy || tz != wz) {
            try {
                Threads.assertMain("carSearchFast");
                level = find(cell, tx, ty, tz);
            } catch (Throwable t) { guard.fail(t); known = false; return cell.getGridSquare(x, y, z); }
            wx = tx >> 3; wy = ty >> 3; wz = tz;
            known = true;
        }
        IsoGridSquare[] l = level;
        return l == null ? null : l[(ty & 7) << 3 | tx & 7];
    }

    private static IsoGridSquare[] find(IsoCell cell, int tx, int ty, int tz) {
        for (int n = 0; n < IsoPlayer.numPlayers; n++) {
            if (cell.chunkMap[n].ignore) continue;
            IsoChunk c = cell.chunkMap[n].getChunkForGridSquare(tx, ty);
            if (c == null || !c.loaded) continue;   // the players' maps share one object per piece
            int i = c.squaresIndexOfLevel(tz);
            return tz < c.minLevel || tz > c.maxLevel || i < 0 || i >= c.squares.length ? null : c.squares[i];
        }
        return null;
    }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassDesc self = ClassDesc.of("pzbutter.CarSearch"), d = ConstantDescs.CD_double;
        return Edit.in(bytes, loader, "zombie/vehicles/BaseVehicle", "breakingObjects", Edit.start(b -> b.invokestatic(self, "begin", ConstantDescs.MTD_void)),
            Edit.at(1, Edit.call("zombie/iso/IsoCell", "getGridSquare", null), (b, e, n) -> b.invokestatic(self, "at",
                MethodTypeDesc.of(ClassDesc.of("zombie.iso.IsoGridSquare"), ClassDesc.of("zombie.iso.IsoCell"), d, d, d))));
    }
}

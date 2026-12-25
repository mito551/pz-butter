package pzbutter;

import java.util.Arrays;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.GridSquareEdgeFacingDirection;
import zombie.iso.objects.IsoWindow;

/** Plan 6 edgeTestFast: hand-written isBlockedTo. The choices (sign-pattern table, shared neighbours, lambda leaves) are recorded in the Plan 6 progress ledger. */
final class EdgeTest {
    private EdgeTest() {}

    /** Step code: who << 2 | edge. who is SELF or OTHER; edge is NORTH, WEST, SOUTH or EAST. */
    private static final int SELF = 0, OTHER = 4;
    private static final int NORTH = 0, WEST = 1, SOUTH = 2, EAST = 3;

    /** Ordered steps per sign pattern, at index (signum(self.x - o.x) + 1) * 3 + signum(self.y - o.y) + 1. */
    private static final int[][] STEPS = new int[9][];

    static {
        for (int sx = -1; sx <= 1; sx++) {
            for (int sy = -1; sy <= 1; sy++) {
                int[] s = new int[8];
                int n = 0;
                if (sx > 0) { s[n++] = SELF | WEST; s[n++] = OTHER | EAST; }
                if (sx < 0) { s[n++] = OTHER | WEST; s[n++] = SELF | EAST; }
                if (sy > 0) { s[n++] = SELF | NORTH; s[n++] = OTHER | SOUTH; }
                if (sy < 0) { s[n++] = OTHER | NORTH; s[n++] = SELF | SOUTH; }
                STEPS[(sx + 1) * 3 + sy + 1] = Arrays.copyOf(s, n);
            }
        }
    }

    /** Single pass over the square's objects testing both IsoWindow and blocked door (halves ArrayList.get traversal vs separate WINDOW + DOOR loops). */
    private static boolean blockedWindowOrDoor(IsoGridSquare sq, GridSquareEdgeFacingDirection dir) {
        Object objs = GridObjects.of(sq);
        if (objs instanceof java.util.ArrayList<?> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                Object o = al.get(i);
                if (o instanceof IsoWindow w && w.isBlocked(dir)) return true;
                if (IsoGridSquare.isBlockedDoor((IsoObject) o, dir)) return true;
            }
            return false;
        }
        Object[] a = GridObjects.hasElements() ? GridObjects.elements(objs) : null;
        for (int i = 0, n = GridObjects.size(objs); i < n; i++) {
            Object o = a != null ? a[i] : GridObjects.get(objs, i);
            if (o instanceof IsoWindow w && w.isBlocked(dir)) return true;
            if (IsoGridSquare.isBlockedDoor((IsoObject) o, dir)) return true;
        }
        return false;
    }

    /** Stock isBlockedTo(o, gs): wall, window, door, then the stair test; first true wins. */
    static boolean blockedTo(IsoGridSquare self, IsoGridSquare o, IsoGridSquare.GetSquare gs) {
        if (o != null && o != self) {
            int[] steps = STEPS[(Integer.signum(self.x - o.x) + 1) * 3 + Integer.signum(self.y - o.y) + 1];
            for (int code : steps) {
                IsoGridSquare sq = (code & OTHER) != 0 ? o : self;
                int edge = code & 3;
                if (edge >= SOUTH) {
                    sq = edge == SOUTH ? sq.getSouth(gs) : sq.getEast(gs);
                    if (sq == null) continue;
                }
                GridSquareEdgeFacingDirection dir = (edge & 1) == 0
                    ? GridSquareEdgeFacingDirection.NORTH_SOUTH : GridSquareEdgeFacingDirection.EAST_WEST;
                if (sq.isWall(dir) || blockedWindowOrDoor(sq, dir)) return true;
            }
        }
        return self.isStairBlockedTo(o);
    }

}

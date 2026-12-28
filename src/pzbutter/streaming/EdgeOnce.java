package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import zombie.iso.IsoGridSquare;
import zombie.iso.objects.GridSquareEdge;
import zombie.util.lambda.TriPredicate;

/**
 * wallTestOnce: whether a wall, a door or a window lies between two squares the game asks from both sides: "do I have one in the west?" and then "does
 * my western neighbour have one in the east?", which looks up the square east of it, me, and asks the first question again. For two squares side by side
 * the first question is the whole answer. Any thread; no state.
 */
public final class EdgeOnce {
    private EdgeOnce() {}

    public static final Guard guard = Guard.auto("wallTestOnce");

    /** IsoGridSquare.isEdgeElementTo: 1 yes, 0 no, -1 the game's way (squares that are not side by side). Public: the rewritten class calls it. */
    public static int between(IsoGridSquare a, IsoGridSquare b, TriPredicate<IsoGridSquare, GridSquareEdge, IsoGridSquare.GetSquare> has, IsoGridSquare.GetSquare squares) {
        if (!guard.on || b == null || a.z != b.z) return -1;
        int dx = a.x - b.x, dy = a.y - b.y;
        if (dx * dx + dy * dy != 1) return -1;
        return has.test(dx + dy > 0 ? a : b, dx != 0 ? GridSquareEdge.WEST : GridSquareEdge.NORTH, squares) ? 1 : 0;
    }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        return Edit.in(bytes, loader, "zombie/iso/IsoGridSquare", "isEdgeElementTo", Edit.start(b -> {
            var game = b.newLabel();
            b.aload(0).aload(1).aload(2).aload(3).invokestatic(ClassDesc.of("pzbutter.EdgeOnce"), "between",
                MethodTypeDesc.of(ConstantDescs.CD_int, sq, sq, ClassDesc.of("zombie.util.lambda.TriPredicate"), ClassDesc.of("zombie.iso.IsoGridSquare$GetSquare")))
                .dup().iflt(game).ireturn().labelBinding(game).pop();
        }));
    }
}

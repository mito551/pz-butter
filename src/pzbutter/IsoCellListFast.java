package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.areas.IsoBuilding;

/**
 * Fast IsoCell.CanBuildingSquareOccludePlayer:
 * - Hoists square coordinates and occluder list size.
 * - Reads BuildingDef once per building (instead of 4 getDef() calls).
 * - Replaces Rectangle.setBounds + Rectangle.contains with 4 primitive integer bounds compares.
 */
public final class IsoCellListFast {
    private IsoCellListFast() {}

    static final String CLS = "zombie/iso/IsoCell";

    public static boolean canBuildingSquareOccludePlayer(IsoCell cell, IsoGridSquare square, int playerIndex) {
        ArrayList<IsoBuilding> oc = cell.playerOccluderBuildings.get(playerIndex);
        int n = oc.size();
        if (n == 0) return false;
        int sx = square.x;
        int sy = square.y;
        int sx1 = sx + 1;
        int sy1 = sy + 1;
        for (int i = 0; i < n; i++) {
            BuildingDef def = oc.get(i).def;
            if (sx1 >= def.x && sx <= def.x2 && sy1 >= def.y && sy <= def.y2) {
                return true;
            }
        }
        return false;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CLS)) return Miss.because("IsoCellListFast.rewrite: wrong class");
        String desc = "(Lzombie/iso/IsoGridSquare;I)Z";
        if (Rewrites.method(m, "CanBuildingSquareOccludePlayer", desc) == null) {
            return Miss.because("IsoCellListFast.rewrite: CanBuildingSquareOccludePlayer missing");
        }
        ClassDesc self = ClassDesc.of("pzbutter.IsoCellListFast");
        ClassDesc cell = ClassDesc.of("zombie.iso.IsoCell");
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        return FastTransform.replaceBody(m, loader, "CanBuildingSquareOccludePlayer", desc, cb -> cb
            .aload(0).aload(1).iload(2)
            .invokestatic(self, "canBuildingSquareOccludePlayer", MethodTypeDesc.of(ConstantDescs.CD_boolean, cell, sq, ConstantDescs.CD_int))
            .ireturn());
    }
}

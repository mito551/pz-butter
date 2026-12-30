package pzbutter;

import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import zombie.core.skinnedmodel.model.ExtendedPlacementDrawer;
import zombie.core.textures.TextureDraw;

/**
 * An item under extended placement draws two things: its model and a ring. Viewpoint takes the model out of the frame while it captures items for
 * its own picture, but not the ring, and it draws no frames between the game's steps while a frame holds a drawer it does not know. True 3D Items
 * marks every item near the player this way, so one item on the floor cost all extra frames (54 a second became 29, 2026-12-30). While Viewpoint
 * captures, the ring now goes back to its pool at once; the isometric view keeps it.
 */
public final class VpItemRing {
    private VpItemRing() {}

    static final String CLS = "viewpoint/models/Models";

    static byte[] rewrite(byte[] b, ClassLoader l) {
        ClassDesc drawer = ClassDesc.ofInternalName("zombie/core/textures/TextureDraw$GenericDrawer");
        return Edit.in(b, l, CLS, "capture", Edit.at(1, Edit.field(Opcode.GETSTATIC, CLS, "capturing"), (cb, e, _) -> {
            Label stock = cb.newLabel();
            cb.with(e).aload(0).invokestatic(ClassDesc.of("pzbutter.VpItemRing"), "drop", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, drawer))
                .ifeq(stock).iconst_1().ireturn().labelBinding(stock).with(e);
        }));
    }

    public static boolean drop(boolean capturing, TextureDraw.GenericDrawer d) {
        if (!capturing || !(d instanceof ExtendedPlacementDrawer)) return false;
        d.postRender();   // only gives it back to the pool
        return true;
    }
}

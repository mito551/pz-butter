package pzbutter;

import java.lang.classfile.Opcode;

/**
 * vpServerExtraFrames: Viewpoint draws frames of its own between the game's steps (30 steps a second), but not on a server, where every frame
 * then needs a full step. Its one question whether this is a client is answered with no; all its other conditions stay.
 */
final class VpServerFrames {
    private VpServerFrames() {}

    static final String CLS = "viewpoint/game/FixedTick";

    static byte[] rewrite(byte[] b, ClassLoader l) {
        return Edit.in(b, l, CLS, "why", Edit.at(1, Edit.field(Opcode.GETSTATIC, "zombie/network/GameClient", "client"), (cb, _, _) -> cb.iconst_0()));
    }
}

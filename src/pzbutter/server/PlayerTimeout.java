package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/**
 * playerUpdateTimeoutSec: how long a connected player may send no update before the anti-cheat counts a warning ("Player update timeout"; the
 * fourth one kicks). The game's 30 seconds are fixed in its code; a player with many mods can still be loading for longer than that.
 */
@On(Threads.Kind.ANY)
public final class PlayerTimeout {
    private PlayerTimeout() {}

    static final String CLS = "zombie/network/anticheats/PacketValidator";
    static final long STOCK = 30_000L;

    /** The time a reset starts anew, in ms. Every connection is reset at login, so the constructor's own 30 seconds are never waited for. Public: the rewritten class calls it. */
    public static long ms() {
        try { int s = Settings.num("playerUpdateTimeoutSec"); return s > 0 ? s * 1000L : STOCK; } catch (Throwable t) { return STOCK; }
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, CLS, "playerUpdateTimeoutReset", Edit.at(1, Edit.constant(STOCK),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.PlayerTimeout"), "ms", MethodTypeDesc.ofDescriptor("()J"))));
    }
}

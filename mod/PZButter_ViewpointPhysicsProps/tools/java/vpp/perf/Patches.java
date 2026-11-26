package vpp.perf;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
public final class Patches {
    private Patches() {}

    /** P2 */
    @Patch(className = "vpp.Render", methodName = "follow")
    public static class RenderFollow {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object md, @Patch.Argument(1) int n, @Patch.Argument(2) Object key) {
            try { return Follow.call(md, n, key); } catch (Throwable t) { Follow.gate.fail(t); return false; }
        }
    }

    /** P3. Until proven the original runs and its answer is compared; "skipped" is carried so a gate change mid-call cannot lose the answer. */
    @Patch(className = "vpp.RealCollision", methodName = "ignoreSquare")
    public static class IgnoreSquare {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (!ZombieGuard.gate.on) return false;
                boolean player = c instanceof IsoPlayer;
                p = ZombieGuard.predicts(player, player && ((IsoPlayer) c).isLocalPlayer());
                s = p && ZombieGuard.check.proven();
                return s;
            } catch (Throwable t) { ZombieGuard.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(2) boolean vanilla, @Patch.Return(readOnly = false) boolean ret,
                                @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (s) ret = vanilla;
                else if (p) ZombieGuard.check.observe(ret == vanilla);
            } catch (Throwable t) { ZombieGuard.gate.fail(t); }
        }
    }
}

package vpp.perf;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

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

    /** P4. Only a player whose game value passes the original's own early return can cost anything, so only that is memoised. */
    @Patch(className = "vpp.Steps", methodName = "heightAboveFloor")
    public static class StepHeight {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                    @Patch.Local("v") Float v, @Patch.Local("s") boolean s) {
            try {
                if (!StepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) return false;
                v = StepMemo.get(c, c.getX(), c.getY(), c.getZ(), vanilla);
                s = v != null && StepMemo.check.proven();
                return s;
            } catch (Throwable t) { StepMemo.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                @Patch.Return(readOnly = false) float ret, @Patch.Local("v") Float v, @Patch.Local("s") boolean s) {
            try {
                if (s) { ret = v; return; }
                if (!StepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) return;
                if (v != null) StepMemo.check.observe(v == ret);
                StepMemo.put(c, c.getX(), c.getY(), c.getZ(), vanilla, ret);
            } catch (Throwable t) {
                StepMemo.gate.fail(t);
                if (s) ret = vanilla;
            }
        }
    }

    /** P5 (held) */
    @Patch(className = "vpp.Posed", methodName = "scan")
    public static class PosedScan {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return ScanRate.skip(); } catch (Throwable t) { ScanRate.gate.fail(t); return false; }
        }
    }

    /** P6 (held). Skipped = false: Viewpoint bakes the object, and the original never registers it. */
    @Patch(className = "vpp.Posed", methodName = "claim")
    public static class PosedClaim {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object o, @Patch.Local("baked") boolean baked) {
            try {
                baked = Bake.gate.on && o instanceof IsoObject && Bake.bakeable((IsoObject) o);
                return baked;
            } catch (Throwable t) { Bake.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("baked") boolean baked) {
            if (baked) ret = false;
        }
    }

    /** P6 (held): the sweep must not register what is baked. */
    @Patch(className = "vpp.Posed", methodName = "take")
    public static class PosedTake {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGridSquare g) {
            try { return Bake.gate.on && Bake.skipSquare(g); } catch (Throwable t) { Bake.gate.fail(t); return false; }
        }
    }
}

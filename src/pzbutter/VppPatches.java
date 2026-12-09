package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

/** One advice class per item; nothing else. Every body is swallowed on failure. */
@Uses({"modViewpointPhysicsProps"})
@On(Threads.Kind.ANY)
public final class VppPatches {
    private VppPatches() {}

    /** P2 */
    @Patch(className = "vpp.Render", methodName = "follow")
    public static class RenderFollow {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object md, @Patch.Argument(1) int n, @Patch.Argument(2) Object key) {
            try { return VppFollow.call(md, n, key); } catch (Throwable t) { VppFollow.gate.fail(t); return false; }
        }
    }

    /** P3. Until proven the original runs and its answer is compared; "skipped" is carried so a gate change mid-call cannot lose the answer. */
    @Patch(className = "vpp.RealCollision", methodName = "ignoreSquare")
    public static class IgnoreSquare {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (!VppZombieGuard.gate.on) return false;
                boolean player = c instanceof IsoPlayer;
                p = VppZombieGuard.predicts(player, player && ((IsoPlayer) c).isLocalPlayer());
                s = p && VppZombieGuard.check.proven();
                return s;
            } catch (Throwable t) { VppZombieGuard.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(2) boolean vanilla, @Patch.Return(readOnly = false) boolean ret,
                                @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (s) ret = vanilla;
                else if (p) VppZombieGuard.check.observe(ret == vanilla);
            } catch (Throwable t) { VppZombieGuard.gate.fail(t); }
        }
    }

    /** P4. Only a player whose game value passes the original's own early return can cost anything, so only that is memoised. */
    @Patch(className = "vpp.Steps", methodName = "heightAboveFloor")
    public static class StepHeight {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                    @Patch.Local("v") Float v, @Patch.Local("s") boolean s) {
            try {
                if (!VppStepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) return false;
                v = VppStepMemo.get(c, c.getX(), c.getY(), c.getZ(), vanilla);
                s = v != null && VppStepMemo.check.proven();
                return s;
            } catch (Throwable t) { VppStepMemo.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                @Patch.Return(readOnly = false) float ret, @Patch.Local("v") Float v, @Patch.Local("s") boolean s) {
            try {
                if (s) { ret = v; return; }
                if (!VppStepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) return;
                if (v != null) VppStepMemo.check.observe(v == ret);
                VppStepMemo.put(c, c.getX(), c.getY(), c.getZ(), vanilla, ret);
            } catch (Throwable t) {
                VppStepMemo.gate.fail(t);
                if (s) ret = vanilla;
            }
        }
    }

    /** C-205b: vpp.Props.kind, both overloads (an IsoObject asks through its sprite, a sprite asks directly); only a sprite with a name is memoised. */
    @Patch(className = "vpp.Props", methodName = "kind")
    public static class PropsKind {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object a, @Patch.Local("m") Object m, @Patch.Local("n") String n) {
            try {
                if (!VppKindMemo.gate.on || !(a instanceof zombie.iso.sprite.IsoSprite)) { m = VppKindMemo.MISS; return false; }
                n = ((zombie.iso.sprite.IsoSprite) a).name;
                if (n == null) { m = VppKindMemo.MISS; return false; }
                m = VppKindMemo.kind(a, n);
                return m != VppKindMemo.MISS && VppKindMemo.check.proven();
            } catch (Throwable t) { VppKindMemo.gate.fail(t); m = VppKindMemo.MISS; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object a,
                                @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret,
                                @Patch.Local("m") Object m, @Patch.Local("n") String n) {
            try {
                if (n == null || !VppKindMemo.gate.on) return;
                if (m != VppKindMemo.MISS && VppKindMemo.check.proven()) { ret = m; return; }
                if (m != VppKindMemo.MISS) VppKindMemo.check.observe(m == ret);
                VppKindMemo.putKind(a, n, ret);
            } catch (Throwable t) { VppKindMemo.gate.fail(t); }
        }
    }

    /** C-205b: vpp.Rides.kindOf(IsoSprite). */
    @Patch(className = "vpp.Rides", methodName = "kindOf")
    public static class RidesKindOf {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object a, @Patch.Local("m") int m, @Patch.Local("n") String n) {
            try {
                m = VppKindMemo.RIDE_MISS;
                if (!VppKindMemo.gate.on || !(a instanceof zombie.iso.sprite.IsoSprite)) return false;
                n = ((zombie.iso.sprite.IsoSprite) a).name;
                if (n == null) return false;
                m = VppKindMemo.ride(a, n);
                return m != VppKindMemo.RIDE_MISS && VppKindMemo.check.proven();
            } catch (Throwable t) { VppKindMemo.gate.fail(t); m = VppKindMemo.RIDE_MISS; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object a, @Patch.Return(readOnly = false) int ret, @Patch.Local("m") int m, @Patch.Local("n") String n) {
            try {
                if (n == null || !VppKindMemo.gate.on) return;
                if (m != VppKindMemo.RIDE_MISS && VppKindMemo.check.proven()) { ret = m; return; }
                if (m != VppKindMemo.RIDE_MISS) VppKindMemo.check.observe(m == ret);
                VppKindMemo.putRide(a, n, ret);
            } catch (Throwable t) { VppKindMemo.gate.fail(t); }
        }
    }

    /** P5 (held) */
    @Patch(className = "vpp.Posed", methodName = "scan")
    public static class PosedScan {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VppScanRate.skip(); } catch (Throwable t) { VppScanRate.gate.fail(t); return false; }
        }
    }

    /** P6 (held). Skipped = false: Viewpoint bakes the object, and the original never registers it. */
    @Patch(className = "vpp.Posed", methodName = "claim")
    public static class PosedClaim {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object o, @Patch.Local("baked") boolean baked) {
            try {
                baked = VppBake.gate.on && o instanceof IsoObject && VppBake.bakeable((IsoObject) o);
                return baked;
            } catch (Throwable t) { VppBake.gate.fail(t); return false; }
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
            try { return VppBake.gate.on && VppBake.skipSquare(g); } catch (Throwable t) { VppBake.gate.fail(t); return false; }
        }
    }
}

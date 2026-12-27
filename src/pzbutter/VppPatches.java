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
            try { return VppState.Follow.call(md, n, key); } catch (Throwable t) { VppState.Follow.gate.fail(t); return false; }
        }
    }

    /** I-186 */
    @Patch(className = "vpp.Render", methodName = "draw")
    public static class RenderDraw {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VppState.OldWorld.stale(); } catch (Throwable t) { VppState.OldWorld.gate.fail(t); return false; }
        }
    }

    /** C-360: the numbers of a model file's line without a text pattern per line (0.4 to 0.6 % of the game thread in a drive, 2026-12-26). */
    @Patch(className = "vpp.Shape", methodName = "nums")
    public static class ShapeNums {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String line, @Patch.Argument(1) int n, @Patch.Local("r") float[] r) {
            try { r = VppState.Nums.of(line, n); } catch (Throwable t) { VppState.Nums.gate.fail(t); r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) float[] ret, @Patch.Local("r") float[] r) { if (r != null) ret = r; }
    }

    /** P3. Until proven the original runs and its answer is compared. */
    @Patch(className = "vpp.RealCollision", methodName = "ignoreSquare")
    public static class IgnoreSquare {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (!VppState.ZombieGuard.gate.on) return false;
                boolean player = c instanceof IsoPlayer;
                p = VppState.ZombieGuard.predicts(player, player && VppState.RemoteFloor.local((IsoPlayer) c));
                s = p && VppState.ZombieGuard.check.proven();
                return s;
            } catch (Throwable t) { VppState.ZombieGuard.gate.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(2) boolean vanilla, @Patch.Return(readOnly = false) boolean ret,
                                @Patch.Local("p") boolean p, @Patch.Local("s") boolean s) {
            try {
                if (s) ret = vanilla;
                else if (p) VppState.ZombieGuard.check.observe(ret == vanilla);
            } catch (Throwable t) { VppState.ZombieGuard.gate.fail(t); }
        }
    }

    /** P4. Only a player whose game value passes the original's own early return is memoised. */
    @Patch(className = "vpp.Steps", methodName = "heightAboveFloor")
    public static class StepHeight {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                    @Patch.Local("v") float v, @Patch.Local("s") boolean s) {
            try {
                if (!VppState.StepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) { v = Float.NaN; return false; }
                v = VppState.StepMemo.get(c, c.getX(), c.getY(), c.getZ(), vanilla);
                s = !Float.isNaN(v) && VppState.StepMemo.check.proven();
                return s;
            } catch (Throwable t) { VppState.StepMemo.gate.fail(t); v = Float.NaN; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) IsoGameCharacter c, @Patch.Argument(1) float vanilla,
                                @Patch.Return(readOnly = false) float ret, @Patch.Local("v") float v, @Patch.Local("s") boolean s) {
            try {
                if (s) { ret = v; return; }
                if (!VppState.StepMemo.gate.on || !(c instanceof IsoPlayer) || vanilla <= 0.005f) return;
                if (!Float.isNaN(v)) VppState.StepMemo.check.observe(v == ret);
                VppState.StepMemo.put(c, c.getX(), c.getY(), c.getZ(), vanilla, ret);
            } catch (Throwable t) {
                VppState.StepMemo.gate.fail(t);
                if (s) ret = vanilla;
            }
        }
    }

    /** C-205b: vpp.Props.kind, both overloads; only a sprite with a name is memoised. */
    @Patch(className = "vpp.Props", methodName = "kind")
    public static class PropsKind {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object a, @Patch.Local("m") Object m, @Patch.Local("n") String n) {
            try {
                if (!VppState.KindMemo.gate.on || !(a instanceof zombie.iso.sprite.IsoSprite)) { m = VppState.KindMemo.MISS; return false; }
                n = ((zombie.iso.sprite.IsoSprite) a).name;
                if (n == null) { m = VppState.KindMemo.MISS; return false; }
                m = VppState.KindMemo.kind(a, n);
                return m != VppState.KindMemo.MISS && VppState.KindMemo.check.proven();
            } catch (Throwable t) { VppState.KindMemo.gate.fail(t); m = VppState.KindMemo.MISS; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object a,
                                @net.bytebuddy.asm.Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Object ret,
                                @Patch.Local("m") Object m, @Patch.Local("n") String n) {
            try {
                if (n == null || !VppState.KindMemo.gate.on) return;
                if (m != VppState.KindMemo.MISS && VppState.KindMemo.check.proven()) { ret = m; return; }
                if (m != VppState.KindMemo.MISS) VppState.KindMemo.check.observe(m == ret);
                VppState.KindMemo.putKind(a, n, ret);
            } catch (Throwable t) { VppState.KindMemo.gate.fail(t); }
        }
    }

    /** C-205b: vpp.Rides.kindOf(IsoSprite). */
    @Patch(className = "vpp.Rides", methodName = "kindOf")
    public static class RidesKindOf {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object a, @Patch.Local("m") int m, @Patch.Local("n") String n) {
            try {
                m = VppState.KindMemo.RIDE_MISS;
                if (!VppState.KindMemo.gate.on || !(a instanceof zombie.iso.sprite.IsoSprite)) return false;
                n = ((zombie.iso.sprite.IsoSprite) a).name;
                if (n == null) return false;
                m = VppState.KindMemo.ride(a, n);
                return m != VppState.KindMemo.RIDE_MISS && VppState.KindMemo.check.proven();
            } catch (Throwable t) { VppState.KindMemo.gate.fail(t); m = VppState.KindMemo.RIDE_MISS; return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Object a, @Patch.Return(readOnly = false) int ret, @Patch.Local("m") int m, @Patch.Local("n") String n) {
            try {
                if (n == null || !VppState.KindMemo.gate.on) return;
                if (m != VppState.KindMemo.RIDE_MISS && VppState.KindMemo.check.proven()) { ret = m; return; }
                if (m != VppState.KindMemo.RIDE_MISS) VppState.KindMemo.check.observe(m == ret);
                VppState.KindMemo.putRide(a, n, ret);
            } catch (Throwable t) { VppState.KindMemo.gate.fail(t); }
        }
    }

    /** P5 (held) */
    @Patch(className = "vpp.Posed", methodName = "scan")
    public static class PosedScan {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return VppState.ScanRate.skip(); } catch (Throwable t) { VppState.ScanRate.gate.fail(t); return false; }
        }
    }

    /** P6 (held). Skipped = false: Viewpoint bakes the object, and the original never registers it. */
    @Patch(className = "vpp.Posed", methodName = "claim")
    public static class PosedClaim {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object o, @Patch.Local("baked") boolean baked) {
            try {
                baked = VppState.Bake.gate.on && o instanceof IsoObject && VppState.Bake.bakeable((IsoObject) o);
                return baked;
            } catch (Throwable t) { VppState.Bake.gate.fail(t); return false; }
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
            try { return VppState.Bake.gate.on && VppState.Bake.skipSquare(g); } catch (Throwable t) { VppState.Bake.gate.fail(t); return false; }
        }
    }
}

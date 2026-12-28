package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

import zombie.core.skinnedmodel.animation.AnimationPlayer;

/**
 * Plan 10 vehicle hooks: one holder per game method. Advice is inlined into the game class, so it reaches only public
 * members: each holder's advice is one call into a public static shim here, which catches its own Throwable into the
 * feature's Guard.
 */
@On(Threads.Kind.ANY)
public final class VehiclePatches {
    private VehiclePatches() {}

    public static void init() {
        Features.run("VehicleFixes", VehicleFixes::init);
        Features.run("PhysicsStep", PhysicsStep::init);
    }

    /** BaseVehicle.addKeyToGloveBox entry: true skips the body (no container to add into). */
    @Guarded(value = "VehicleFixes.gloveGuard", orElse = "false", check = true)
    public static boolean onGloveBox(Object vehicle) {
        zombie.vehicles.BaseVehicle v = (zombie.vehicles.BaseVehicle) vehicle;
        zombie.vehicles.VehiclePart part = v.getPartById("GloveBox");
        boolean partExists = part != null;
        boolean containerNull = part != null && part.getItemContainer() == null;
        if (VehicleFixes.skipGloveBox(partExists, containerNull)) {
            VehicleFixes.gloveSkipped++;
            return true;
        }
        return false;
    }

    /** BaseVehicle.updateAnimationPlayer entry: true skips a standing part's bones. */
    @Guarded(value = "VehicleFixes.animGuard", orElse = "false", check = true)
    public static boolean onAnimPart(Object vehicle, Object player, Object part) {
        return pzbutter.horde.Cars.update((zombie.vehicles.BaseVehicle) vehicle, (AnimationPlayer) player, (zombie.vehicles.VehiclePart) part);
    }

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "addKeyToGloveBox")
    @Uses({"gloveBoxFix"})
    public static class GloveBox {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object vehicle) {
            return VehiclePatches.onGloveBox(vehicle);
        }
    }

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "updateAnimationPlayer")
    @Uses({"entity"})
    public static class UpdateAnimationPlayer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object player, @Patch.Argument(1) Object part) {
            return VehiclePatches.onAnimPart(self, player, part);
        }
    }
}

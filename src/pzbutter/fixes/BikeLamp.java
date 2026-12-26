package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.HandWeapon;

/**
 * bikeLampHold: a ridden Bicycle! bike is a weapon in both hands, and one with a lamp says it is a light. Viewpoint Advanced Movement then holds
 * it like a flashlight: the bike hangs from the right hand, beside its rider. A bike is no flashlight; a loose bike lamp still is.
 */
@On(Threads.Kind.ANY)
public final class BikeLamp {
    private BikeLamp() {}

    public static final Guard guard = Guard.auto("bikeLampHold");

    static boolean bike(boolean weapon, String type) { return weapon && type != null && type.startsWith("Bicycle."); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean held(IsoPlayer player, boolean right) {
        InventoryItem item = right ? player.getPrimaryHandItem() : player.getSecondaryHandItem();
        return item instanceof HandWeapon && bike(true, item.getFullType());
    }

    /** Skipped = 0: no flashlight in that hand. */
    @Patch(className = "com.viewpointmovement.core.PoseApplier", methodName = "torchKind")
    @Uses({"bikeLampHold"})
    public static class TorchKind {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) IsoPlayer player, @Patch.Argument(1) boolean right) { return held(player, right); }
    }
}

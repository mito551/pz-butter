package pzbutter;

import java.lang.invoke.VarHandle;
import me.zed_0xff.zombie_buddy.Patch;

/** applianceIdle: washing machines, dryers and stoves that are off run their whole update every tick. When nothing in it can act, it is skipped. Checked in the game: switching a machine off that is off changes nothing. */
@On(Threads.Kind.ANY)
public final class ApplianceIdle {
    private ApplianceIdle() {}

    public static final Guard guard = Guard.auto("applianceIdle");

    /** static final VarHandles let HotSpot C2 constant-fold field loads into single memory instructions. */
    private static final class DryerH {
        static final VarHandle ACTIVE = Game.field(zombie.iso.objects.ClothingDryerLogic.class, "activated", boolean.class);
        static final VarHandle SOUND = Game.field(zombie.iso.objects.ClothingDryerLogic.class, "soundInstance", long.class);
        static final VarHandle LAST = Game.field(zombie.iso.objects.ClothingDryerLogic.class, "lastUpdate", float.class);
    }

    private static final class WasherH {
        static final VarHandle ACTIVE = Game.field(zombie.iso.objects.ClothingWasherLogic.class, "activated", boolean.class);
        static final VarHandle SOUND = Game.field(zombie.iso.objects.ClothingWasherLogic.class, "soundInstance", long.class);
        static final VarHandle LAST = Game.field(zombie.iso.objects.ClothingWasherLogic.class, "lastUpdate", float.class);
    }

    private static final class StoveH {
        static final VarHandle HEAT = Game.field(zombie.iso.objects.IsoStove.class, "currentTemperature", float.class);
    }

    /** Off, silent, and its last update already closed. */
    static boolean idle(boolean active, long sound, float lastUpdate) { return !active && sound == -1 && lastUpdate == -1f; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean dryer(Object o) {
        return !(boolean) DryerH.ACTIVE.get(o) && (long) DryerH.SOUND.get(o) == -1L && (float) DryerH.LAST.get(o) == -1f;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean washer(Object o) {
        return !(boolean) WasherH.ACTIVE.get(o) && (long) WasherH.SOUND.get(o) == -1L && (float) WasherH.LAST.get(o) == -1f;
    }

    /** A cold, silent stove that is off: only its light is looked after, by the same call the update ends with. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean stove(Object o) {
        var s = (zombie.iso.objects.IsoStove) o;
        if (s.Activated() || s.emitter != null || zombie.network.GameClient.client || (float) StoveH.HEAT.get(s) != 0f) return false;
        s.checkLightSourceActive();
        return true;
    }

    @Patch(className = "zombie.iso.objects.ClothingDryerLogic", methodName = "update", strictMatch = true)
    @Uses({"applianceIdle"})
    public static class Dryer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return dryer(self); }
    }

    @Patch(className = "zombie.iso.objects.ClothingWasherLogic", methodName = "update", strictMatch = true)
    @Uses({"applianceIdle"})
    public static class Washer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return washer(self); }
    }

    @Patch(className = "zombie.iso.objects.IsoStove", methodName = "update", strictMatch = true)
    @Uses({"applianceIdle"})
    public static class Stove {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return stove(self); }
    }
}

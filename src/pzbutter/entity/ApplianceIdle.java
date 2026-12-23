package pzbutter;

import java.lang.invoke.VarHandle;
import me.zed_0xff.zombie_buddy.Patch;

/** applianceIdle: washing machines, dryers and stoves that are off run their whole update every tick. When nothing in it can act, it is skipped. Checked in the game: switching a machine off that is off changes nothing. */
@On(Threads.Kind.ANY)
public final class ApplianceIdle {
    private ApplianceIdle() {}

    public static final Guard guard = new Guard("applianceIdle");

    @Guarded("guard")
    static void init() { guard.arm(); }

    private record Fields(VarHandle active, VarHandle sound, VarHandle last) {
        static Fields of(Class<?> c) { return new Fields(Game.field(c, "activated", boolean.class), Game.field(c, "soundInstance", long.class), Game.field(c, "lastUpdate", float.class)); }
        boolean idle(Object o) { return ApplianceIdle.idle((boolean) active.get(o), (long) sound.get(o), (float) last.get(o)); }
    }
    private static Fields dryer, washer;
    private static VarHandle heat;

    /** Off, silent, and its last update already closed. */
    static boolean idle(boolean active, long sound, float lastUpdate) { return !active && sound == -1 && lastUpdate == -1f; }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean dryer(Object o) { if (dryer == null) dryer = Fields.of(zombie.iso.objects.ClothingDryerLogic.class); return dryer.idle(o); }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean washer(Object o) { if (washer == null) washer = Fields.of(zombie.iso.objects.ClothingWasherLogic.class); return washer.idle(o); }

    /** A cold, silent stove that is off: only its light is looked after, by the same call the update ends with. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean stove(Object o) {
        var s = (zombie.iso.objects.IsoStove) o;
        if (heat == null) heat = Game.field(zombie.iso.objects.IsoStove.class, "currentTemperature", float.class);
        if (s.Activated() || s.emitter != null || zombie.network.GameClient.client || (float) heat.get(s) != 0f) return false;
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

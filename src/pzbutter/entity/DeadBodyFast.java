package pzbutter;

import java.util.function.BooleanSupplier;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.GameTime;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.id.ObjectIDType;

/**
 * deadBodyFast (audit S-02): IsoDeadBody.updateBodies copies and walks every corpse each frame, and writes an animal corpse's
 * deathAge into its mod data each time. Rot stages and removal are timed in game hours, so one pass per game minute is enough.
 * A fake-dead corpse wakes when a player comes near, so while one exists every frame runs.
 */
@On(Threads.Kind.ANY)
public final class DeadBodyFast {
    public static final Guard guard = Guard.auto("deadBodyFast");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("deadBodyFast");
    private static long lastMinute = Long.MIN_VALUE;
    /** Conservative until the first full pass finishes; set true whenever any corpse enters or becomes fake-dead. */
    private static volatile boolean hasFakeDead = true;

    static { WorldExit.join("deadBodyFast", DeadBodyFast::resetState); }

    private static void resetState() { lastMinute = Long.MIN_VALUE; hasFakeDead = true; }

    /** skipOn for updateBodies. Never throws; a miss runs the stock pass. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip() {
        long minute = (long) (GameTime.getInstance().getWorldAgeHours() * 60);
        if (minute != lastMinute) { lastMinute = minute; return false; }
        if (hasFakeDead) return false;
        WORK.increment();
        return true;
    }

    /** Reconciles hasFakeDead after a real updateBodies pass runs (once per game minute, or while a fake-dead exists). */
    @Guarded("guard")
    public static void afterPass(boolean skipped) {
        if (!skipped) hasFakeDead = anyFakeDead();
    }

    /** Called when a corpse is added to the world. */
    @Guarded("guard")
    public static void noteAdded(IsoDeadBody self) {
        if (self != null && self.isFakeDead()) hasFakeDead = true;
    }

    /** Called when a corpse is marked fake-dead. */
    @Guarded("guard")
    public static void noteFakeDead(boolean fakeDead) {
        if (fakeDead) hasFakeDead = true;
    }

    static boolean skip(long minute, BooleanSupplier fakeDead) {
        if (minute != lastMinute) { lastMinute = minute; return false; }
        return !fakeDead.getAsBoolean();
    }

    static boolean skipCached(long minute) {
        if (minute != lastMinute) { lastMinute = minute; return false; }
        return !hasFakeDead;
    }

    static void reconcileForTest(boolean any) { hasFakeDead = any; }

    private static boolean anyFakeDead() {
        for (Object body : ObjectIDType.DeadBody.getObjects()) if (body instanceof IsoDeadBody b && b.isFakeDead()) return true;
        return false;
    }

    static void resetForTest() { resetState(); guard.rearm(); }

    @Patch(className = "zombie.iso.objects.IsoDeadBody", methodName = "updateBodies")
    @Uses({"deadBodyFast"})
    public static class UpdateBodies {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("s") boolean s) { s = DeadBodyFast.skip(); return s; }

        @Patch.OnExit
        public static void exit(@Patch.Local("s") boolean s) { DeadBodyFast.afterPass(s); }
    }

    @Patch(className = "zombie.iso.objects.IsoDeadBody", methodName = "addToWorld")
    @Uses({"deadBodyFast"})
    public static class Added {
        @Patch.OnExit
        public static void exit(@Patch.This IsoDeadBody self) { DeadBodyFast.noteAdded(self); }
    }

    @Patch(className = "zombie.iso.objects.IsoDeadBody", methodName = "setFakeDead")
    @Uses({"deadBodyFast"})
    public static class MarkedFakeDead {
        @Patch.OnExit
        public static void exit(@Patch.Argument(0) boolean fakeDead) { DeadBodyFast.noteFakeDead(fakeDead); }
    }
}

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
    public static final Guard guard = new Guard("deadBodyFast");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("deadBodyFast");
    private static long lastMinute = Long.MIN_VALUE;

    @Guarded("guard")
    public static void init() {
        guard.arm();
        WorldExit.join("deadBodyFast", () -> lastMinute = Long.MIN_VALUE);
    }

    /** skipOn for updateBodies. Never throws; a miss runs the stock pass. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip() {
        boolean skip = skip((long) (GameTime.getInstance().getWorldAgeHours() * 60), DeadBodyFast::anyFakeDead);
        if (skip) WORK.increment();
        return skip;
    }

    static boolean skip(long minute, BooleanSupplier fakeDead) {
        if (minute != lastMinute) { lastMinute = minute; return false; }
        return !fakeDead.getAsBoolean();
    }

    private static boolean anyFakeDead() {
        for (Object body : ObjectIDType.DeadBody.getObjects()) if (body instanceof IsoDeadBody b && b.isFakeDead()) return true;
        return false;
    }

    static void resetForTest() { lastMinute = Long.MIN_VALUE; guard.rearm(); }

    @Patch(className = "zombie.iso.objects.IsoDeadBody", methodName = "updateBodies")
    @Uses({"deadBodyFast"})
    public static class UpdateBodies {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return DeadBodyFast.skip(); }
    }
}

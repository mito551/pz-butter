package pzbutter;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * carFleeSoundEvery: a running engine makes the sound that frightens animals in every update. Each one lasts 16 updates, goes into the
 * sound list of every chunk within three times its radius (about 400) and in multiplayer over the network, so sixteen of them say the
 * same thing at any time. Animals run from the loudest one near them; with one in four there are still four.
 */
@On(Threads.Kind.ANY)
public final class AnimalFleeSound {
    private AnimalFleeSound() {}

    public static final Guard guard = new Guard("carFleeSoundEvery");
    static int every = 1;
    /** Updates left until an engine's next sound. */
    private static final Map<Object, int[]> LEFT = Collections.synchronizedMap(new WeakHashMap<>());
    private static final LongAdder WORK = Work.counter("carFleeSoundEvery");

    @Guarded("guard")
    public static void init() {
        every = Settings.num("carFleeSoundEvery");
        if (every > 1) guard.arm();
        WorldExit.join("carFleeSoundEvery", LEFT::clear).holds(LEFT::size);
    }

    /** Whether this update makes the sound; {@code left} counts down to the next one. */
    static boolean due(int[] left, int every) {
        if (every > 1 && left[0] > 0) { left[0]--; return false; }
        left[0] = every - 1;
        return true;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(Object engine) {
        if (due(LEFT.computeIfAbsent(engine, e -> new int[1]), every)) return false;
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.vehicles.VehicleEngine", methodName = "emitAnimalFleeingWorldSound")
    @Uses({"carFleeSoundEvery"})
    public static class Emit {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return skip(self); }
    }
}

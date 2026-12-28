package pzbutter;

import java.lang.ref.WeakReference;
import java.util.Arrays;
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

    private static final class Slot extends WeakReference<Object> {
        int left;
        Slot(Object engine) { super(engine); }
    }

    /** Updates left until an engine's next sound; direct-mapped front cache avoids locking WeakHashMap on hits. */
    private static final Slot[] CACHE = new Slot[64];
    private static final WeakHashMap<Object, Slot> LEFT = new WeakHashMap<>();
    private static final LongAdder WORK = Work.counter("carFleeSoundEvery");

    @Guarded("guard")
    public static void init() {
        every = Settings.num("carFleeSoundEvery");
        guard.on = every > 1;   // not arm(): it reads the key as a switch, and "4" is not "on"
        WorldExit.join("carFleeSoundEvery", AnimalFleeSound::clear).holds(AnimalFleeSound::size);
    }

    private static void clear() {
        Arrays.fill(CACHE, null);
        synchronized (LEFT) { LEFT.clear(); }
    }

    private static int size() { synchronized (LEFT) { return LEFT.size(); } }

    /** Whether this update makes the sound; {@code left} counts down to the next one. */
    static boolean due(int[] left, int every) {
        if (every > 1 && left[0] > 0) { left[0]--; return false; }
        left[0] = every - 1;
        return true;
    }

    private static Slot lookup(Object engine, int idx) {
        Slot s;
        synchronized (LEFT) {
            s = LEFT.get(engine);
            if (s == null) LEFT.put(engine, s = new Slot(engine));
        }
        CACHE[idx] = s;
        return s;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(Object engine) {
        if (engine == null) return false;
        int idx = (System.identityHashCode(engine) * 0x9E3779B9) >>> 26;
        Slot s = CACHE[idx];
        if (s == null || !s.refersTo(engine)) s = lookup(engine, idx);
        int ev = every, l = s.left;
        if (ev > 1 && l > 0) {
            s.left = l - 1;
            WORK.increment();
            return true;
        }
        s.left = ev - 1;
        return false;
    }

    @Patch(className = "zombie.vehicles.VehicleEngine", methodName = "emitAnimalFleeingWorldSound")
    @Uses({"carFleeSoundEvery"})
    public static class Emit {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return skip(self); }
    }
}

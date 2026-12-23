package pzbutter;

import java.util.concurrent.atomic.AtomicInteger;
import me.zed_0xff.zombie_buddy.Patch;

/** poolReturnGuard: an object handed back to its pool twice makes the game throw in the middle of whatever it was doing. The second hand-back is ignored; the pool already has the object. */
@On(Threads.Kind.ANY)
public final class PoolReturnGuard {
    private PoolReturnGuard() {}

    public static final Guard guard = new Guard("poolReturnGuard");

    @Guarded("guard")
    static void init() { guard.arm(); }

    private static final AtomicInteger said = new AtomicInteger();

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean again(Object item) {
        if (!(item instanceof zombie.util.IPooledObject p) || !p.isFree()) return false;
        if (said.get() < 5 && said.incrementAndGet() <= 5) Log.say("poolReturnGuard: a " + item.getClass().getName() + " was handed back twice; ignored");
        return true;
    }

    @Patch(className = "zombie.util.Pool", methodName = "release", strictMatch = true)
    @Uses({"poolReturnGuard"})
    public static class Release {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object item) { return again(item); }
    }
}

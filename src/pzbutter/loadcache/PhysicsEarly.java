package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.physics.Bullet;
import zombie.gameStates.GameLoadingState;

/**
 * physicsMeshEarly (audit B-12, the physics half): the world loader queues the physics meshes only after the whole world has
 * initialised and then waits for them. The same queueing also runs when the loader starts on the vehicle textures, before
 * the world initialises, so the file threads read them meanwhile. Stock's later call finds the assets already asked for.
 */
@On(Threads.Kind.ANY)
public final class PhysicsEarly {
    private PhysicsEarly() {}

    public static final Guard guard = new Guard("physicsMeshEarly");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("physicsMeshEarly");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    @Guarded("guard")
    public static void queue() {
        if (Thread.currentThread() != GameLoadingState.loader) return;   // vehicle textures also load elsewhere
        Bullet.startLoadingPhysicsMeshes();
        WORK.increment();
    }

    @Patch(className = "zombie.vehicles.BaseVehicle", methodName = "LoadAllVehicleTextures", strictMatch = true)
    @Uses({"physicsMeshEarly"})
    public static class Early {
        @Patch.OnEnter
        public static void enter() { queue(); }
    }
}

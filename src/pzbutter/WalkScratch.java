package pzbutter;

import java.util.ArrayList;
import org.joml.Vector3f;
import zombie.iso.Vector2;
import zombie.iso.Vector3;

/**
 * entityUpdateParallel (8b-2 F-REVIEW): an AI state is one object for all zombies, and calm walkers run on frame workers. The
 * states' temporaries (PipeRewrites.STATE_TEMPS, each written before it is read) are a worker's own copy there; every other thread keeps the state's objects.
 * Public because game classes call it.
 */
public final class WalkScratch {
    private WalkScratch() {}

    private static final ThreadLocal<Vector2> TARGET = ThreadLocal.withInitial(Vector2::new);
    private static final ThreadLocal<Vector3f> ATTACK_SPOT = ThreadLocal.withInitial(Vector3f::new);

    public static Vector2 temp(Vector2 own) { return worker() ? TARGET.get() : own; }

    public static Vector3f worldPos(Vector3f own) { return worker() ? ATTACK_SPOT.get() : own; }

    // reached on workers only with entityUpdateSafeStates off
    private static final ThreadLocal<Vector2> LUNGE = ThreadLocal.withInitial(Vector2::new);
    private static final ThreadLocal<Vector3f> VEHICLE_SPOT = ThreadLocal.withInitial(Vector3f::new);
    private static final ThreadLocal<Vector3> GROUND = ThreadLocal.withInitial(Vector3::new), GROUND_BONE = ThreadLocal.withInitial(Vector3::new);

    public static Vector2 lungeTemp(Vector2 own) { return worker() ? LUNGE.get() : own; }

    public static Vector3f vehicleSpot(Vector3f own) { return worker() ? VEHICLE_SPOT.get() : own; }

    public static Vector3 groundVector(Vector3 own) { return worker() ? GROUND.get() : own; }

    public static Vector3 groundBone(Vector3 own) { return worker() ? GROUND_BONE.get() : own; }

    private static final ThreadLocal<ArrayList<Object>> CORPSES = ThreadLocal.withInitial(ArrayList::new);

    /** IsoZombie.updateSearchForCorpse's list: emptied, filled and emptied again within one call. */
    @SuppressWarnings("rawtypes")
    public static ArrayList corpses(ArrayList own) { return worker() ? CORPSES.get() : own; }

    private static boolean worker() { return Thread.currentThread() instanceof LuaGate.Worker; }
}

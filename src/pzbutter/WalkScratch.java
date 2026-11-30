package pzbutter;

import org.joml.Vector3f;
import zombie.iso.Vector2;

/**
 * entityUpdateParallel (8b-2 F-REVIEW): WalkTowardState is one object for all zombies, and calm walkers run on frame workers. Its
 * two temporaries (each written before it is read) are a worker's own copy there; every other thread keeps the state's objects.
 * Public because game classes call it.
 */
public final class WalkScratch {
    private WalkScratch() {}

    private static final ThreadLocal<Vector2> TARGET = ThreadLocal.withInitial(Vector2::new);
    private static final ThreadLocal<Vector3f> ATTACK_SPOT = ThreadLocal.withInitial(Vector3f::new);

    public static Vector2 temp(Vector2 own) { return Thread.currentThread() instanceof LuaGate.Worker ? TARGET.get() : own; }

    public static Vector3f worldPos(Vector3f own) { return Thread.currentThread() instanceof LuaGate.Worker ? ATTACK_SPOT.get() : own; }
}

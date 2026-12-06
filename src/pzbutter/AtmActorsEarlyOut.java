package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/**
 * P9: world.SnowActors.capture takes the Main monitor first and only then runs its early-out tests (offsets 11-51: the boolean
 * argument, active(Main.sim), a non-null character whose class is exactly IsoZombie, tag "LAST"); any false one returns without
 * effect. Run the same pure tests before the lock and skip the call when the original would return. Render thread.
 */
public final class AtmActorsEarlyOut {
    private AtmActorsEarlyOut() {}

    public static final AddonGate gate = new AddonGate(AtmGateConfig.CFG, "actorsEarlyOut");

    static final String ZOMBIE = "zombie.characters.IsoZombie";

    /** The negation of the original's conjunction. */
    public static boolean skip(boolean flag, boolean active, String characterClass, Object tag) {
        return !(flag && active && ZOMBIE.equals(characterClass) && "LAST".equals(String.valueOf(tag)));
    }

    private static VarHandle SIM;
    private static MethodHandle ACTIVE;
    private static volatile boolean bound;

    private static boolean bind() {
        if (bound) return true;
        try {
            Class<?> main = AddonGate.cls("wt.atmospherics.world.Main");
            Class<?> sim = AddonGate.cls("wt.atmospherics.world.Simulation");
            Class<?> actors = AddonGate.cls("wt.atmospherics.world.SnowActors");
            SIM = AddonGate.staticField(main, "sim", sim);
            ACTIVE = MethodHandles.privateLookupIn(actors, MethodHandles.lookup())
                    .findStatic(actors, "active", MethodType.methodType(boolean.class, sim))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            bound = true;
        } catch (Throwable t) {
            gate.off("lookup: " + t);
        }
        return bound;
    }

    /** OnEnter: true to skip. active() only reads fields (Main.started, Settings, Simulation.pz/snowDepth). */
    public static boolean enter(Object character, Object tag, boolean flag) throws Throwable {
        if (!gate.on || !bind()) return false;
        Object sim = SIM.get();
        boolean active = (boolean) ACTIVE.invokeExact(sim);
        return skip(flag, active, character == null ? null : character.getClass().getName(), tag);
    }
}

package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.function.BooleanSupplier;

/**
 * Viewpoint's LuaTimes times every Lua event handler call (two nanoTime and an IdentityHashMap lookup per call) although only the overlay's
 * report is gated. Here calling/called are skipped while no one has asked for the report lately: the overlay asks through line() every frame
 * it shows the Lua row. The switch back to "not sampling" happens only in frame() with no event or call in flight, so a calling that ran
 * is always matched by its called. A called that finds depth 0 returns at once in Viewpoint's code, so the other mix (calling skipped, called run) is safe too.
 */
public final class VpLuaGate {
    private VpLuaGate() {}

    public static final AddonGate gate = new AddonGate(VpGateConfig.CFG, "vpLuaTimes");
    /** Frames the timing stays on after the last ask. */
    static final int HOLD = 30;

    static volatile boolean sampling;
    static long frame;
    static long askedAt;
    /** Test seam: no event handler and no call in flight. */
    public static volatile BooleanSupplier idle = VpLuaGate::liveIdle;

    private static VarHandle eventDepth, callDepth;
    private static boolean resolved;

    public static boolean skip() { return gate.on && !sampling; }

    /** LuaTimes.line() runs: the overlay wants numbers. */
    public static void asked() {
        askedAt = frame;
        sampling = true;
    }

    /** LuaTimes.frame() runs once per frame, on the game thread. */
    public static void frame() {
        frame++;
        if (sampling && frame - askedAt > HOLD && idle.getAsBoolean()) sampling = false;
    }

    static boolean liveIdle() {
        try {
            if (!resolved) {
                Class<?> k = AddonGate.cls("viewpoint.game.LuaTimes");
                eventDepth = AddonGate.staticField(k, "eventDepth", int.class);
                callDepth = AddonGate.staticField(k, "callDepth", int.class);
                resolved = true;
            }
            return (int) eventDepth.get() == 0 && (int) callDepth.get() == 0;
        } catch (Throwable t) {
            gate.off("the LuaTimes depth fields are missing: " + t);
            return false;
        }
    }

    public static void reset() { sampling = false; frame = 0; askedAt = 0; gate.on = true; idle = VpLuaGate::liveIdle; }
}

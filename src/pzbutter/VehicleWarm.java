package pzbutter;

import java.util.ArrayList;

import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * vehicleWarm: starts the vehicle-texture load at the main menu instead of inside the world-load
 * barrier (covers Lugli_FastLoading's VehicleTextureWarm). Fed in slices, not all at once: a
 * decoded texture holds a direct buffer until the render thread uploads it, so loading every
 * script in one call parks every asset worker at the gate budget. Total work and wall time are
 * unchanged; any script not reached here is loaded by the engine's own world-load call, so the
 * floor is stock behaviour. Never fatal.
 */
public final class VehicleWarm {
    private VehicleWarm() {}

    /** Vehicle scripts fed per slice, and the minimum gap between slices (time-paced, not tick-paced: the menu runs at the frame cap). */
    static final int SLICE = 32;
    static final long INTERVAL_MS = 100;

    /** Leave the opening moment of menu time alone (what a queue-depth gate really meant; Lugli ships its absolute gate off). */
    static final long WARM_DELAY_MS = 1500;

    /** Stand down above this share of the buffer budget: past it the gate sleeps workers, and that is the budget itself, not a quarter of it. */
    static final int HIGH_WATER_PCT = 75;

    /** Time seam (ms). */
    static java.util.function.LongSupplier clockMs = () -> System.nanoTime() / 1_000_000L;

    static long firstTickAt;
    static long lastSliceAt;
    static boolean standdownLogged;
    static boolean done;
    static int scripts;
    static int warmed;
    static int waits;
    static long elapsedMs;

    /**
     * Called from the main menu by the shipped lua, on the main thread, once per tick until it
     * answers "done". Returns a short status for the Lua caller.
     */
    @LuaMethod(name = "pzbVehicleWarm", global = true)
    public static String warm() {
        if (done) return "done";
        try {
            long now = clockMs.getAsLong();
            if (now - lastSliceAt < INTERVAL_MS) return "pacing";
            if (firstTickAt == 0L) firstTickAt = now;

            long highWater = FileKnobs.bufferCapBytes() / 100L * HIGH_WATER_PCT;
            boolean backpressure = FileKnobs.liveBytes() > highWater;
            boolean demand = DemandPrio.demandPending();
            boolean early = now - firstTickAt < WARM_DELAY_MS;
            if (backpressure || demand || early) {
                waits++;
                // Say so, once. A silent stand-down is how Lugli's 1.5.0 shipped dead.
                if (!standdownLogged && waits > 50) {
                    standdownLogged = true;
                    Log.say("vehicleWarm: still standing down after " + waits + " ticks (backpressure=" + backpressure + ", demand=" + demand + ")");
                }
                return "waiting";
            }
            lastSliceAt = now;

            // Only a real slice touches the script list: it is the expensive, stateful part.
            zombie.scripting.ScriptManager sm = zombie.scripting.ScriptManager.instance;
            ArrayList<zombie.scripting.objects.VehicleScript> all = sm == null ? null : sm.getAllVehicleScripts();
            if (all == null || all.isEmpty()) {
                done = true;
                Log.say("vehicleWarm: no vehicle scripts; nothing to warm");
                return "done";
            }
            scripts = all.size();

            long t0 = clockMs.getAsLong();
            int end = Math.min(warmed + SLICE, scripts);
            // Main thread only: getSharedTexture mutates a plain HashMap the render and game threads also read.
            // Bulk band: this is work nobody is waiting for; it must never delay what the player opened.
            DemandPrio.bulk(true);
            try {
                while (warmed < end) {
                    zombie.vehicles.BaseVehicle.LoadVehicleTextures(all.get(warmed));
                    warmed++;
                }
            } finally { DemandPrio.bulk(false); }
            elapsedMs += clockMs.getAsLong() - t0;

            if (warmed >= scripts) {
                done = true;
                Log.say("vehicleWarm: queued textures for " + scripts + " vehicle scripts in " + elapsedMs
                    + " ms over " + waits + " backoffs; the world-load call will now be cache hits");
                return "done";
            }
            return warmed + "/" + scripts;
        } catch (Throwable t) {
            done = true;
            Log.say("vehicleWarm: skipped (" + t + ")");
            return "done";
        }
    }

    static void resetForTest() {
        clockMs = () -> System.nanoTime() / 1_000_000L;
        firstTickAt = lastSliceAt = elapsedMs = 0;
        standdownLogged = done = false;
        scripts = warmed = waits = 0;
        DemandPrio.resetForTest();
    }
}

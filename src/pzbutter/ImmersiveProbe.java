package pzbutter;

import java.lang.invoke.VarHandle;

import zombie.vehicles.BaseVehicle;

/**
 * Dev (C-372 task 1, key devImmersiveProbe): what Viewpoint Immersive Weathers' vehicle solver is doing. After each StructuralVehicles.advance(dt)
 * it counts the rigs, the awake ones (the mod's own awake[] flags), the awake rigs without a driver, the rigs whose idle timer was reset this call
 * (idle == 0; with a driver or without one) and an estimate of the substeps run (the mod's own loop: pending = min(pending + dt, 0.04), one
 * 1/600 s step each while pending >= 1/600, when any rig is awake). One log line per 10 s. Changes nothing; never throws.
 */
public final class ImmersiveProbe {
    private ImmersiveProbe() {}

    private static final long WINDOW_NS = 10_000_000_000L;
    private static VarHandle rigs, awake, idle, car;
    private static boolean ready, failed;
    private static long windowStart, frames, rigSum, awakeSum, awakeNoDriverSum, resetDriver, resetNoDriver, substeps, framesWithSteps;
    private static double pending;
    private static long drivenQuiet, drivenNeutral, drivenParked;   // frames, per driven rig
    private static final long[] engine = new long[zombie.vehicles.BaseVehicle.engineStateTypes.values().length];

    static String line(long frames, long rigSum, long awakeSum, long awakeNoDriverSum, long resetDriver, long resetNoDriver, long substeps, long framesWithSteps) {
        double f = Math.max(1, frames);
        return "immersiveProbe: " + frames + " frames, per frame rigs " + fmt(rigSum / f) + " awake " + fmt(awakeSum / f) + " awake-no-driver " + fmt(awakeNoDriverSum / f)
            + ", idle resets with driver " + resetDriver + " without " + resetNoDriver + ", est. substeps " + substeps + " (per frame " + fmt(substeps / f)
            + ", frames stepping " + framesWithSteps + ")";
    }

    private static String fmt(double d) { return String.format(java.util.Locale.ROOT, "%.2f", d); }

    private static boolean init() {
        if (ready) return true;
        if (failed) return false;
        try {
            Class<?> sv = AddonGate.cls("wt.immersive.StructuralVehicles"), rig = AddonGate.cls("wt.immersive.StructuralVehicles$Rig");
            rigs = AddonGate.staticField(sv, "rigs", rig.arrayType());
            awake = AddonGate.staticField(sv, "awake", boolean[].class);
            idle = AddonGate.field(rig, "idle", double.class);
            car = AddonGate.field(rig, "car", Object.class);
            ready = true;
        } catch (Throwable t) {
            failed = true;
            Log.say("immersiveProbe: off, " + t);
        }
        return ready;
    }

    /** advance's exit (any thread that calls it; the game thread). */
    public static void after(double dt) {
        if (failed || !Settings.flag("devImmersiveProbe") || !init()) return;
        try {
            Object[] rs = (Object[]) rigs.getVolatile();
            boolean[] aw = (boolean[]) awake.get();
            if (rs == null || aw == null) return;
            long now = System.nanoTime();
            if (windowStart == 0) windowStart = now;
            frames++;
            int any = 0;
            for (int i = 0; i < rs.length && i < aw.length; i++) {
                Object r = rs[i];
                if (r == null) continue;
                rigSum++;
                boolean driver = car.get(r) instanceof BaseVehicle v && v.getDriver() != null;
                if (driver && car.get(r) instanceof BaseVehicle dv) {
                    engine[dv.getEngineState().ordinal()]++;
                    if (VhState.OccupiedSleep.parked(dv.getCurrentSpeedKmHour())) drivenParked++;
                    var c = dv.getController();
                    var k = c == null ? null : c.clientControls;
                    if (k == null || VhState.OccupiedSleep.neutral(k.steering, k.forward, k.backward, k.brake, k.shift)) drivenNeutral++;
                    if (VhState.OccupiedSleep.quiet(dv)) drivenQuiet++;
                }
                if (aw[i]) { awakeSum++; any++; if (!driver) awakeNoDriverSum++; }
                if ((double) idle.get(r) == 0) { if (driver) resetDriver++; else resetNoDriver++; }
            }
            if (any > 0) {
                pending = Math.min(pending + dt, 0.04);
                int n = (int) (pending * 600);
                pending -= n / 600.0;
                substeps += n;
                if (n > 0) framesWithSteps++;
            }
            if (now - windowStart >= WINDOW_NS) {
                Log.say(line(frames, rigSum, awakeSum, awakeNoDriverSum, resetDriver, resetNoDriver, substeps, framesWithSteps));
                StringBuilder e = new StringBuilder();
                for (var t : zombie.vehicles.BaseVehicle.engineStateTypes.values()) if (engine[t.ordinal()] > 0) e.append(t).append('=').append(engine[t.ordinal()]).append(' ');
                Log.say("immersiveProbe: driven rigs, frames by engine state " + e + "; parked (<1 km/h) " + drivenParked + ", neutral controls " + drivenNeutral + ", quiet by the sleep rule " + drivenQuiet);
                drivenQuiet = drivenNeutral = drivenParked = 0;
                java.util.Arrays.fill(engine, 0);
                Log.say("immersiveProbe: Viewpoint's report: " + viewpoint());
                windowStart = now;
                frames = rigSum = awakeSum = awakeNoDriverSum = resetDriver = resetNoDriver = substeps = framesWithSteps = 0;
            }
        } catch (Throwable t) { failed = true; Log.say("immersiveProbe: off, " + t); }
    }

    /** What Viewpoint counted in its last 10 s; "builds by cause" is what C-360 asks for. */
    private static Object viewpoint() {
        try { return AddonGate.staticField(AddonGate.cls("viewpoint.platform.Profile"), "report", String.class).getVolatile(); }
        catch (Throwable t) { return "none, " + t; }
    }
}

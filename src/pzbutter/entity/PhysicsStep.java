package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Plan 34 V-SMOOTH: {@code vehicleSmooth=locked} and {@code physicsStepHz}. Stock steps Bullet at a fixed 100 Hz, so at most
 * frame rates a car advances an uneven number of steps per frame and the view judders. Locked: while frames come evenly, the
 * step rate is the smallest multiple of the frame rate that is at least 100 Hz, and the carried remainder is held at half a
 * step, so jitter never changes the number of steps in a frame.
 *
 * C-004: uneven frames (no cap, VRR) get 400 Hz. With recorded frame times of a drive at about 400 fps (2026-12-26) the car stood still in 74 to 78 % of the frames
 * at 100 Hz and in 10 to 17 % at 400 Hz, and a step costs little (100 a second: 0.2 to 0.4 % of the game thread). That is why there is no drawing between two steps here:
 * nothing has to be shifted for the picture and put back. Viewpoint does its own drawing between ticks.
 *
 * On a server too (C-564): the driver's own game steps the car, the server and the other players only get places. Those carry the time of the physics clock,
 * which advances by whole milliseconds, so what a frame leaves over is carried to the next one ({@link #millis}).
 */
@On(Threads.Kind.MAIN)
public final class PhysicsStep {
    private PhysicsStep() {}

    public static final Guard guard = new Guard("vehicleSmooth");

    private static final float STOCK_DT = 0.01f, UNEVEN_DT = 0.0025f;
    /** P3.2: maximum Bullet substeps in a single frame under {@code physicsHitchClamp} (40 ms at 100 Hz). */
    static final int MAX_SUBSTEPS = 4;
    /** P3.2: maximum carried simulation backlog after a long hitch (100 ms); excess is dropped to avoid a hitch spiral. */
    static final float MAX_BACKLOG_SEC = 0.100f;
    /** Frames a rate must hold before it is taken. */
    private static final int HOLD = 60;
    /** Share of the debt forgotten per frame: absorbs a frame rate that is off its nominal value by up to 0.5 % (59.94). */
    private static final double LEAK = 0.005;

    private static boolean locked;
    private static boolean hitchClamp;
    private static float fixedDt;   // 0 = none
    private static float dt = STOCK_DT;
    private static float clampBacklog;
    private static double debt;
    private static int fps, candidate, held, frames;

    static {
        WorldExit.join("physicsHitchClamp", PhysicsStep::clearClamp);
    }

    private static void clearClamp() {
        clampBacklog = 0f;
        debt = 0;
    }

    private static java.io.Writer log;   // devPhysicsStepLog
    private static int logged;

    static void init() {
        try {
            if (Settings.flag("devPhysicsStepLog")) {
                var file = Dirs.out("physsteps.out");
                file.getParentFile().mkdirs();
                logTo(new java.io.BufferedWriter(new java.io.FileWriter(file)));
                Log.say("devPhysicsStepLog: one line per physics frame in " + file);
            }
            configure(Settings.flag("vehicleSmooth") ? "locked" : "off", Settings.num("physicsStepHz"), Settings.flag("physicsHitchClamp"));
            if (!Settings.enabled) { guard.on = false; hitchClamp = false; }
            Log.say("vehicleSmooth: mode '" + Settings.text("vehicleSmooth").trim() + "', physicsStepHz " + Settings.num("physicsStepHz") + ", locked " + locked + ", hitchClamp " + hitchClamp + ", guard " + guard.on + ", enabled " + Settings.enabled);
        } catch (Throwable t) {
            guard.fail(t);
            guard.on = false;
            hitchClamp = false;
        }
    }

    static void configure(String mode, int hz) {
        configure(mode, hz, false);
    }

    static void configure(String mode, int hz, boolean clamp) {
        locked = "locked".equalsIgnoreCase(mode);
        fixedDt = hz > 0 ? 1f / Math.max(30, hz) : 0f;
        hitchClamp = clamp;
        guard.on = locked || fixedDt > 0;
        dt = STOCK_DT;
        clampBacklog = 0f;
        debt = 0;
        fps = candidate = held = frames = 0;
    }

    /** In updatePhysic, in place of every 0.01f. */
    public static float dt() { return dt; }

    /** In updatePhysic, in place of the 10 ms that advance the physics clock. */
    public static float dtMs() { return dt == STOCK_DT ? 10f : dt * 1000f; }

    private static float leftMs;

    /** In updatePhysic, in place of the cast to whole milliseconds. */
    public static long millis(float ms) {
        if (dt == STOCK_DT) return (long) ms;
        float t = ms + leftMs;
        long whole = (long) t;
        leftMs = t - whole;
        return whole;
    }

    /**
     * In place of the 30 that BaseVehicle multiplies a hit's push with: Bullet holds a force for one step (applyCentralForceToVehicle adds to the body's total
     * force), so half the step needs twice the force for the same bump.
     */
    public static float push() { return dt == STOCK_DT ? 30f : 30f * STOCK_DT / dt; }

    /** Starts the step log on {@code out}; null flushes and ends it. */
    static void logTo(java.io.Writer out) {
        try {
            if (log != null) log.flush();
            log = out;
            logged = 0;
            if (out != null) out.write("nanos delta_ms steps step_hz\n");
        } catch (Throwable t) {
            log = null;
            Log.say("devPhysicsStepLog off: " + t);
        }
    }

    /** The frame's delta and the carried remainder: picks this frame's step and returns what the game adds to the remainder. */
    public static float advance(float delta, float localTime) {
        float added = pick(delta, localTime);
        if (log != null) record(delta, localTime + added);
        return added;
    }

    /** One line per frame: the steps are the whole ones the game will take out of {@code time}. */
    private static void record(float delta, float time) {
        try {
            log.write(System.nanoTime() + " " + delta * 1000f + " " + (time < dt ? 0 : (int) (time / dt)) + " " + Math.round(10 / dt) / 10f + "\n");
            if (++logged % 120 == 0) log.flush();   // a quit loses at most these
        } catch (Throwable t) {
            log = null;
            Log.say("devPhysicsStepLog off: " + t);
        }
    }

    private static boolean firstCall;

    private static float pick(float delta, float localTime) {
        if (!firstCall) { firstCall = true; Log.say("vehicleSmooth: first physics frame: guard " + guard.on + ", locked " + locked + ", hitchClamp " + hitchClamp + ", on a server " + Side.mpClient() + ", delta " + delta * 1000f + " ms, thread " + Thread.currentThread().getName()); }
        if (!guard.on) {
            dt = STOCK_DT;
            return hitchClamp ? clampDelta(delta, localTime, STOCK_DT, MAX_SUBSTEPS) : delta;
        }
        try {
            if (!locked) {
                dt = fixedDt;
                return hitchClamp ? clampDelta(delta, localTime, dt, Math.max(MAX_SUBSTEPS, (int) Math.ceil(0.040f / dt))) : delta;
            }
            if (!(delta > 0f)) return delta;   // paused: nothing to learn, the step stays
            watch(delta);
            if (fps == 0) {
                dt = fixedDt > 0 ? fixedDt : UNEVEN_DT;
                return hitchClamp ? clampDelta(delta, localTime, dt, Math.max(MAX_SUBSTEPS, (int) Math.ceil(0.040f / dt))) : delta;
            }
            int k = Math.max(1, (99 + fps) / fps);
            dt = 1f / (fps * k);
            // the game gets exactly n steps and keeps half a step; real time not yet simulated is the debt
            debt = (debt + delta - k * (double) dt) * (1 - (Side.mpClient() ? 0 : LEAK));   // on a server the clock that stamps the places must not fall behind
            int n = k;
            if (Math.abs(debt) > 1.5 * dt) {   // beyond jitter: one step a frame, a hitch all at once (or capped under hitchClamp)
                int m = Math.abs(debt) > 4 * dt ? (int) Math.round(debt / dt) : (int) Math.signum(debt);
                m = Math.max(m, -k);
                if (hitchClamp) {
                    int maxSteps = Math.max(MAX_SUBSTEPS, k + 2);
                    m = Math.min(m, maxSteps - k);
                }
                n += m;
                debt -= m * (double) dt;
                if (hitchClamp && debt > MAX_BACKLOG_SEC) debt = MAX_BACKLOG_SEC;
            }
            return (n + 0.5f) * dt - localTime;
        } catch (Throwable t) {
            guard.fail(t);
            dt = STOCK_DT;
            return delta;
        }
    }

    /** Caps a frame's simulation advance to {@code maxSteps * stepDt}, carrying up to {@link #MAX_BACKLOG_SEC} to later frames. */
    private static float clampDelta(float delta, float localTime, float stepDt, int maxSteps) {
        if (!(delta > 0f)) return delta;
        float avail = localTime + delta + clampBacklog;
        float cap = maxSteps * stepDt;
        if (avail <= cap + stepDt * 0.5f) {
            float out = delta + clampBacklog;
            clampBacklog = 0f;
            return out;
        }
        float target = cap + stepDt * 0.01f;
        clampBacklog = Math.min(avail - target, MAX_BACKLOG_SEC);
        return Math.max(0f, target - localTime);
    }

    private static final int WINDOW = 64;
    private static final float[] recent = new float[WINDOW], sorted = new float[WINDOW];

    /**
     * The rate is the median of the last 64 frame times, so hitches do not move it (a running mean read a hitchy 60 cap as 59);
     * uneven means more than a quarter of those frames are over 10 % away from the median.
     */
    private static void watch(float delta) {
        if (hitchClamp && VpTickProbe.isBehind()) return;   // ignore Viewpoint FixedTick catch-up deltas so locked Hz stays steady
        recent[frames++ % WINDOW] = delta;
        if (frames < WINDOW) return;
        System.arraycopy(recent, 0, sorted, 0, WINDOW);
        java.util.Arrays.sort(sorted);   // ponytail: a sort of 64 floats once a frame; a running median if it ever shows in a profile
        float median = sorted[WINDOW / 2];
        int off = 0;
        for (float d : sorted) if (Math.abs(d - median) > median * 0.1f) off++;
        double rate = 1.0 / median;
        if (frames % 1800 == 0 && ++watched <= 10) Log.say("vehicleSmooth: median frame " + median * 1000f + " ms, " + off + " of " + WINDOW + " frames over 10 % off, rate taken " + fps);
        int now;
        if (off > WINDOW / 4) now = 0;
        else if (near(rate, fps)) { held = 0; return; }
        else now = near(rate, candidate) ? candidate : nominal(rate);
        if (now == fps) { held = 0; return; }
        if (now != candidate) { candidate = now; held = 0; }
        if (++held >= HOLD) { fps = now; held = 0; report(); }
    }

    private static int reports, watched;

    private static void report() {
        if (++reports > 20) return;
        Log.say(fps == 0 ? "vehicleSmooth: frames uneven, physics at " + Math.round(1 / (fixedDt > 0 ? fixedDt : UNEVEN_DT)) + " Hz"
            : "vehicleSmooth: frames even at " + fps + " fps, physics at " + fps * Math.max(1, (99 + fps) / fps) + " Hz");
    }

    private static boolean near(double rate, int of) { return of > 0 && Math.abs(rate - of) < of * 0.015; }

    /** The common display rate or cap within 2 % of the measured one (a cap that overshoots every frame), else the rounded rate. */
    private static int nominal(double rate) {
        for (int r : COMMON_RATES) if (Math.abs(rate - r) < r * 0.02) return r;
        return (int) Math.round(rate);
    }

    private static final int[] COMMON_RATES = {30, 50, 60, 72, 75, 90, 100, 120, 144, 165, 180, 200, 240, 360};

    /** Swaps updatePhysic's step constants for dt() and passes the frame delta through advance(); null on any other shape. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/core/physics/WorldSimulation")) return pzbutter.Miss.because("PhysicsStep.rewrite: !m.thisClass().asInternalName().equals(\"zombie/core/physics/WorldSimulation\")");
        int steps = 0, millis = 0, deltas = 0, casts = 0;
        for (MethodModel x : m.methods()) {
            CodeModel code = x.code().orElse(null);
            if (code == null || !x.methodName().equalsString("updatePhysic")) continue;
            for (CodeElement e : code) {
                if (constant(e, STOCK_DT)) steps++;
                if (constant(e, 10f)) millis++;
                if (isDelta(e)) deltas++;
                if (isCast(e)) casts++;
            }
        }
        if (steps != 6 || millis != 1 || deltas != 1 || casts != 1) return pzbutter.Miss.because("PhysicsStep.rewrite: steps != 6 || millis != 1 || deltas != 1 || casts != 1");
        ClassDesc self = ClassDesc.of("zombie.core.physics.WorldSimulation");
        ClassDesc me = ClassDesc.of("pzbutter.PhysicsStep");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updatePhysic"),
            (CodeBuilder cb, CodeElement e) -> {
                if (constant(e, STOCK_DT)) cb.invokestatic(me, "dt", MethodTypeDesc.of(ConstantDescs.CD_float));
                else if (constant(e, 10f)) cb.invokestatic(me, "dtMs", MethodTypeDesc.of(ConstantDescs.CD_float));
                else if (isDelta(e)) {
                    cb.with(e);
                    cb.aload(0).getfield(self, "localTime", ConstantDescs.CD_float);
                    cb.invokestatic(me, "advance", MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float));
                } else if (isCast(e)) cb.invokestatic(me, "millis", MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_float));
                else cb.with(e);
            }));
    }

    /** BaseVehicle: the 30 of both push methods (hit objects, bodies under the car) comes from push(); null on any other shape. */
    static byte[] rewritePush(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        java.util.Set<String> in = java.util.Set.of("applyAccumulatedImpulsesFromHitObjectsToPhysics", "applyAllImpulsesFromProneCharacters");
        int n = 0;
        for (MethodModel x : m.methods())
            if (in.contains(x.methodName().stringValue()) && x.code().isPresent()) for (CodeElement e : x.code().get()) if (constant(e, 30f)) n++;
        if (n != 14) return pzbutter.Miss.because("PhysicsStep.rewritePush: " + n + " constants of 30, not 14");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> in.contains(x.methodName().stringValue()), (cb, e) -> {
            if (constant(e, 30f)) cb.invokestatic(ClassDesc.of("pzbutter.PhysicsStep"), "push", MethodTypeDesc.of(ConstantDescs.CD_float));
            else cb.with(e);
        }));
    }

    private static boolean constant(CodeElement e, float v) {
        return e instanceof ConstantInstruction c && c.constantValue() instanceof Float f && f == v;
    }

    private static boolean isCast(CodeElement e) { return e instanceof ConvertInstruction c && c.opcode() == Opcode.F2L; }

    private static boolean isDelta(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().stringValue().equals("getPhysicsSecondsSinceLastUpdate");
    }
}

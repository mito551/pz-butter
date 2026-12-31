package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;
import java.util.Random;

final class PhysicsStepTest {
    static void run() {
        rewriteTakesEveryConstant();
        offIsStock();
        for (int fps : new int[] {30, 60, 75, 90, 120, 144, 165, 240}) lockedGivesTheSameCountEveryFrame(fps, fps);
        lockedGivesTheSameCountEveryFrame(59.94f, 60);
        hitchesDoNotChangeTheRate();
        slowCapSnapsToItsNominalRate();
        unevenPacingGets400();
        fixedRate();
        clockKeepsThePartsOfAMillisecond();
        pauseKeepsTheLock();
        stepLogCountsWhatTheGameWillRun();
        hitchClampCapsStockAndMp();
        hitchClampCapsLockedMode();
        hitchClampIgnoresViewpointCatchup();
        VpTickProbe.resetForTest();
        PhysicsStep.configure("off", 0);
    }

    private static void rewriteTakesEveryConstant() {
        byte[] stock = FastTest.bytes("zombie/core/physics/WorldSimulation.class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = PhysicsStep.rewrite(stock, l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "rewritten class verifies: " + FastTransform.verifyError(out, l));
        check(stepConstants(stock) == 7 && stepConstants(out) == 0, "6 step lengths and 1 millisecond length: " + stepConstants(stock) + " -> " + stepConstants(out));
        check(PhysicsStep.rewrite(out, l) == null, "no stock constant left: another shape, left alone");
        check(PhysicsStep.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        byte[] car = FastTest.bytes("zombie/vehicles/BaseVehicle.class"), pushed = PhysicsStep.rewritePush(car, l);
        check(pushed != null && FastTransform.verifyError(pushed, l) == null, "the push methods of the installed game");
        check(PhysicsStep.rewritePush(pushed, l) == null && PhysicsStep.rewritePush(stock, l) == null, "no 30 left, and another class: left alone");
    }

    private static int stepConstants(byte[] cf) {
        int n = 0;
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.methodName().equalsString("updatePhysic"))
                for (var e : m.code().orElseThrow())
                    if (e instanceof ConstantInstruction c && c.constantValue() instanceof Float f && (f == 0.01f || f == 10f)) n++;
        return n;
    }

    /** The game's loop: localTime takes the delta, whole steps of dt leave it. */
    private static final class Sim {
        float local;
        double stepped, real;

        int frame(float delta) {
            real += delta;
            local += PhysicsStep.advance(delta, local);
            float dt = PhysicsStep.dt();
            if (local < dt) return 0;
            int n = (int) (local / dt);
            local -= n * dt;
            stepped += n * dt;
            return n;
        }
    }

    private static void offIsStock() {
        PhysicsStep.configure("off", 0);
        check(PhysicsStep.advance(0.016f, 0.003f) == 0.016f && PhysicsStep.dt() == 0.01f && PhysicsStep.dtMs() == 10f, "off: stock");
        check(PhysicsStep.push() == 30f, "off: the game's own push");
    }

    private static void lockedGivesTheSameCountEveryFrame(float actualFps, int nominal) {
        PhysicsStep.configure("locked", 0);
        Sim s = new Sim();
        Random r = new Random(nominal);
        float period = 1f / actualFps;
        // frames held by a cap or vsync: each timestamp jitters around its own slot, so a late frame is followed by a short one
        float[] late = {0f};
        java.util.function.Supplier<Float> next = () -> {
            float now = (r.nextFloat() - 0.5f) * 0.1f * period, delta = period + now - late[0];
            late[0] = now;
            return delta;
        };
        for (int i = 0; i < 600; i++) s.frame(next.get());
        int k = (int) Math.ceil(100.0 / nominal);
        check(Math.abs(PhysicsStep.dt() - 1f / (nominal * k)) < 1e-7f, actualFps + " fps: step rate " + 1 / PhysicsStep.dt() + ", want " + nominal * k);
        int wrong = 0;
        for (int i = 0; i < 3000; i++) if (s.frame(next.get()) != k) wrong++;
        // a rate off by 0.1 % is absorbed by the phase correction, not by skipped steps
        check(wrong == 0, actualFps + " fps: " + wrong + " frames without exactly " + k + " steps");
        check(Math.abs(s.stepped - s.real) < s.real * 0.005, actualFps + " fps: simulation time drifts " + (s.stepped - s.real) + " s over " + s.real);
    }

    /** S5 in game (2026-11-29): a 60 cap with hitches averaged 59.2 fps and locked physics at 118 Hz. */
    private static void hitchesDoNotChangeTheRate() {
        for (int every : new int[] {12, 20, 30, 60}) {
            PhysicsStep.configure("locked", 0);
            Sim s = new Sim();
            for (int i = 0; i < 3000; i++) {
                s.frame(i % every == every - 1 ? 0.026f : 1f / 60);
                float dt = PhysicsStep.dt();
                check(dt == 0.0025f || Math.abs(dt - 1f / 120) < 1e-7f, "a hitch every " + every + " frames, frame " + i + ": physics at " + 1 / dt + " Hz");
            }
            check(Math.abs(PhysicsStep.dt() - 1f / 120) < 1e-7f, "locked at 120 with a hitch every " + every);
            check(Math.abs(s.stepped - s.real) < s.real * 0.01, "and simulation time keeps up with the hitches: " + (s.stepped - s.real));
        }
    }

    /** A cap that overshoots every frame moves the median too: 59 fps is the 60 cap, not a 118 Hz step. */
    private static void slowCapSnapsToItsNominalRate() {
        for (float[] c : new float[][] {{59.0f, 60}, {58.9f, 60}, {118f, 120}, {141.5f, 144}, {72f, 72}, {75f, 75}}) {
            PhysicsStep.configure("locked", 0);
            Sim s = new Sim();
            for (int i = 0; i < 3000; i++) s.frame(1f / c[0]);
            int want = (int) c[1] * (int) Math.ceil(100.0 / c[1]);
            check(Math.abs(PhysicsStep.dt() - 1f / want) < 1e-7f, c[0] + " fps: physics at " + 1 / PhysicsStep.dt() + " Hz, want " + want);
            check(Math.abs(s.stepped - s.real) < s.real * 0.01, c[0] + " fps: simulation time drifts " + (s.stepped - s.real) + " s over " + s.real);
        }
    }

    private static void unevenPacingGets400() {
        PhysicsStep.configure("locked", 0);
        Sim s = new Sim();
        Random r = new Random(7);
        for (int i = 0; i < 2000; i++) s.frame(0.004f + r.nextFloat() * 0.02f);
        check(PhysicsStep.dt() == 0.0025f, "uneven frames: 400 Hz, got " + PhysicsStep.dt());
        check(Math.abs(PhysicsStep.push() * PhysicsStep.dt() - 0.3f) < 1e-6f, "a hit's push over one step is the game's: 30 for 10 ms");
        check(Math.abs(s.stepped - s.real) < 0.02, "and stock time accounting");
    }

    private static void fixedRate() {
        PhysicsStep.configure("off", 240);
        check(PhysicsStep.advance(0.016f, 0.001f) == 0.016f && PhysicsStep.dt() == 1f / 240 && Math.abs(PhysicsStep.dtMs() - 1000f / 240) < 1e-4f, "fixed 240 Hz");
    }

    /** The physics clock stamps a car's places on a server: at 120 Hz a frame of two steps is 16.67 ms, not 16. */
    private static void clockKeepsThePartsOfAMillisecond() {
        PhysicsStep.configure("off", 120);
        PhysicsStep.advance(1f / 60, 0f);
        long t = 0;
        for (int i = 0; i < 6000; i++) t += PhysicsStep.millis(PhysicsStep.dtMs() * 2);
        check(Math.abs(t - 100_000) <= 60, "100 s of frames: the clock says " + t + " ms");
        PhysicsStep.configure("off", 0);
        PhysicsStep.advance(1f / 60, 0f);
        check(PhysicsStep.millis(20f) == 20 && PhysicsStep.millis(0f) == 0, "off: the game's own cast");
    }

    private static void pauseKeepsTheLock() {
        PhysicsStep.configure("locked", 0);
        Sim s = new Sim();
        for (int i = 0; i < 600; i++) s.frame(1f / 60);
        for (int i = 0; i < 600; i++) s.frame(0f);
        check(s.frame(1f / 60) == 2, "still locked after a pause");
        s.frame(0.25f);   // one hitch
        for (int i = 0; i < 60; i++) s.frame(1f / 60);
        check(s.frame(1f / 60) == 2, "one hitch does not end the lock for long");
    }

    private static void stepLogCountsWhatTheGameWillRun() {
        for (String mode : new String[] {"off", "locked"}) {   // the A/B's off arm is logged too
            PhysicsStep.configure(mode, 0);
            java.io.StringWriter out = new java.io.StringWriter();
            PhysicsStep.logTo(out);
            Sim s = new Sim();
            StringBuilder want = new StringBuilder();
            for (int i = 0; i < 300; i++) want.append(s.frame(1f / 60)).append(',');
            PhysicsStep.logTo(null);
            StringBuilder got = new StringBuilder();
            String[] lines = out.toString().split("\n");
            check(lines[0].equals("nanos delta_ms steps step_hz"), mode + " header: " + lines[0]);
            for (int i = 1; i < lines.length; i++) got.append(lines[i].split(" ")[2]).append(',');
            check(got.toString().equals(want.toString()), mode + ": the log's step counts are the game's");
            check(lines[300].split(" ")[3].equals(mode.equals("off") ? "100.0" : "120.0"), mode + " rate: " + lines[300]);
        }
    }

    private static void hitchClampCapsStockAndMp() {
        PhysicsStep.configure("off", 0, true);
        Sim s = new Sim();
        // Steady 60 fps: untouched
        for (int i = 0; i < 60; i++) {
            int n = s.frame(1f / 60);
            check(n >= 1 && n <= 2, "normal frame steps=" + n);
        }
        // 250 ms hitch: must cap to <= 4 substeps per frame and drain smoothly without spiral
        int hitchSteps = s.frame(0.250f);
        check(hitchSteps == PhysicsStep.MAX_SUBSTEPS, "hitch capped to 4, got " + hitchSteps);
        int maxAfter = 0;
        int totalDrainSteps = hitchSteps;
        for (int i = 0; i < 10; i++) {
            int n = s.frame(1f / 60);
            if (n > maxAfter) maxAfter = n;
            totalDrainSteps += n;
        }
        check(maxAfter <= PhysicsStep.MAX_SUBSTEPS, "drain never exceeds 4 steps, got " + maxAfter);
        // 40 ms executed + <= 100 ms backlog + 10 * 16.67 ms = <= 307 ms -> <= 31 steps (excess > 100 ms was dropped)
        check(totalDrainSteps <= 32, "excess backlog dropped, steps=" + totalDrainSteps);
    }

    private static void hitchClampCapsLockedMode() {
        PhysicsStep.configure("locked", 0, true);
        Sim s = new Sim();
        for (int i = 0; i < 600; i++) s.frame(1f / 60);
        check(Math.abs(PhysicsStep.dt() - 1f / 120) < 1e-7f, "locked at 120 Hz");
        int n = s.frame(0.250f);
        check(n <= PhysicsStep.MAX_SUBSTEPS, "locked mode hitch capped to 4 steps, got " + n);
        for (int i = 0; i < 20; i++) {
            int follow = s.frame(1f / 60);
            check(follow <= PhysicsStep.MAX_SUBSTEPS, "locked mode drain capped to 4, got " + follow);
        }
        check(s.frame(1f / 60) == 2, "returns to steady 2 steps/frame after drain");
    }

    private static void hitchClampIgnoresViewpointCatchup() {
        PhysicsStep.configure("locked", 0, true);
        VpTickProbe.behindTest = () -> false;
        Sim s = new Sim();
        for (int i = 0; i < 600; i++) s.frame(1f / 60);
        check(Math.abs(PhysicsStep.dt() - 1f / 120) < 1e-7f, "locked before catch-up");
        // Feed 200 synthetic erratic deltas while Viewpoint FixedTick reports behind()=true
        VpTickProbe.behindTest = () -> true;
        for (int i = 0; i < 200; i++) s.frame(i % 2 == 0 ? 0.002f : 0.035f);
        check(Math.abs(PhysicsStep.dt() - 1f / 120) < 1e-7f, "Viewpoint catch-up deltas must not break locked Hz, got " + 1 / PhysicsStep.dt());
        VpTickProbe.resetForTest();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("PhysicsStepTest: " + what);
    }
}

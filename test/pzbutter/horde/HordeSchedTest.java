package pzbutter.horde;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import pzbutter.FastTest;
import pzbutter.FastTransform;
import pzbutter.Settings;
import pzbutter.SelfTest;

/** horde scheduler: the pure planning parts (bins, pose periods, the table, Tune's set, the level map) and the ecs swap's shape. */
public final class HordeSchedTest {
    public static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Throwable {
        bin();
        posePeriodTiers();
        tableGuard();
        tuneSet();
        levelMap();
        gibGuards();
        ecsSwapShape();
        guardTrips();
    }

    private static void bin() {
        assert pzbutter.horde.Sched.bin(0) == 0;
        assert pzbutter.horde.Sched.bin(1f) == 4;            // sqrt(1)*4
        assert pzbutter.horde.Sched.bin(4f) == 8;
        assert pzbutter.horde.Sched.bin(1e6f) == pzbutter.horde.Sched.BINS;   // clamped
    }

    /** The 15/10/5 tiers: period base 4/6/12 frames at load 1, never below the visible-rank minimum. */
    private static void posePeriodTiers() {
        for (int seed = 0; seed < 200; seed++) {
            int near = pzbutter.horde.Sched.posePeriod(15f, 10, seed);    // tier 0: 60/15 = 4
            int mid = pzbutter.horde.Sched.posePeriod(10f, 150, seed);    // tier 1: 60/10 = 6
            int far = pzbutter.horde.Sched.posePeriod(5f, 400, seed);     // tier 2: 60/5 = 12
            assert near >= 2 && near <= 5 : "tier 0 period " + near;
            assert mid >= 3 && mid <= 7 : "tier 1 period " + mid;
            assert far >= 4 && far <= 13 : "tier 2 period " + far;
        }
        assert pzbutter.horde.Sched.posePeriod(100f, 5, 3) >= 2 : "the tier minimum holds";
    }

    /** table (pz-horde's rule, unchanged): a period never exceeds the frames the zombie has moved, a fast one is halved until it cannot skip a square (0.75 squares), and never goes under 2. */
    private static void tableGuard() {
        pzbutter.horde.Sched.S s = new pzbutter.horde.Sched.S();
        s.moved = 8; s.v = 0f;
        assert pzbutter.horde.Sched.table(s, 8) == 8;
        s.moved = 4;
        assert pzbutter.horde.Sched.table(s, 8) == 4 : "capped by the moved count";
        s.moved = 0;
        assert pzbutter.horde.Sched.table(s, 8) == 2 : "a zombie that has not moved: the floor";
        s.moved = 8; s.v = 1f;   // 8 frames * 1 sq/frame > 0.75 -> halved to 4, then 2 (floor)
        assert pzbutter.horde.Sched.table(s, 8) == 2;
        s.moved = 8; s.v = 0.05f;   // 8 * 0.05 = 0.4: no skip, the period stays
        assert pzbutter.horde.Sched.table(s, 8) == 8;
        s.moved = 8; s.v = 0.1f;    // 8 * 0.1 = 0.8 > 0.75 -> 4; 4 * 0.1 = 0.4 stays
        assert pzbutter.horde.Sched.table(s, 8) == 4;
        s.moved = 8; s.v = 0.05f;
        assert pzbutter.horde.Sched.table(s, 1) == 2 : "never below 2";
    }

    private static void tuneSet() throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=2\n"));
        pzbutter.horde.Tune.set(0.5f, 150);
        assert pzbutter.horde.Tune.near == 24 + 18 : "near 24..60, q 0.5 -> " + pzbutter.horde.Tune.near;
        assert !pzbutter.horde.Tune.far : "far bit off by default";
        assert pzbutter.horde.Tune.r2 == 60 + 100 && pzbutter.horde.Tune.r4 == 140 + 210 && pzbutter.horde.Tune.r8 == 300 + 250;
        assert pzbutter.horde.Tune.max > 65f && pzbutter.horde.Tune.max < 65f + 155f + 1f;
        assert pzbutter.horde.Tune.touch == 48;
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=2\nhordeNear=true\nhordeFar=true\n"));
        pzbutter.horde.Tune.set(0f, 100);
        assert pzbutter.horde.Tune.near == 20 : "RAW near: the nearest 20";
        assert pzbutter.horde.Tune.far && pzbutter.horde.Tune.touch == 25;
        assert pzbutter.horde.Tune.r8 == 240 : "far: r8 240..740";
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=2\n"));
    }

    /** level: null lets the game answer; a zombie when on gets FULL. */
    private static void levelMap() {
        assert pzbutter.horde.Sched.level(null, new Object(), 60f) == null : "not a zombie: the game's level";
        pzbutter.horde.Sched.on = true;
        try { assert pzbutter.horde.Sched.level(null, new Object(), 60f) == null; }
        finally { pzbutter.horde.Sched.on = false; }
        assert pzbutter.horde.Sched.lv(1).getFrameMod() == 1;
        assert pzbutter.horde.Sched.lv(4).getFrameMod() == 4;
        assert pzbutter.horde.Sched.lv(5).getFrameMod() == 4 : "highest one bit";
        assert pzbutter.horde.Sched.lv(24).getFrameMod() == 16;
    }

    /** gib: only gibs, only on, only without impulses. */
    private static void gibGuards() {
        assert !pzbutter.horde.Sched.gib(null);
        assert !pzbutter.horde.Sched.gib(new Object());
        pzbutter.horde.Sched.on = true;
        try { assert !pzbutter.horde.Sched.gib(new Object()) : "not a gib: the game's path"; }
        finally { pzbutter.horde.Sched.on = false; }
    }

    /** The installed game's separate() calls getECSComponent; the swap sends them to Fast.ecs and verifies. */
    private static void ecsSwapShape() throws Throwable {
        byte[] out = pzbutter.horde.HordeSchedRewrites.ecsSwap(FastTest.bytes("zombie/iso/IsoMovingObject.class"), null);
        assert out != null : "the installed game's separate() calls getECSComponent";
        assert FastTransform.verifyError(out, ClassLoader.getSystemClassLoader()) == null
            : "verifies: " + FastTransform.verifyError(out, ClassLoader.getSystemClassLoader());
        boolean swapped = false;
        for (var m : ClassFile.of().parse(out).methods())
            if (m.methodName().equalsString("separate"))
                for (var e : m.code().orElseThrow())
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/horde/Fast")
                        && i.name().stringValue().equals("ecs")) swapped = true;
        assert swapped : "the call became Fast.ecs";
        assert pzbutter.horde.HordeSchedRewrites.ecsSwap(FastTest.bytes("zombie/GameWindow.class"), null) == null : "another class";
    }

    private static void guardTrips() {
        pzbutter.horde.Sched.guard.arm();
        for (int i = 0; i < 5; i++) pzbutter.horde.Sched.guard.fail(new RuntimeException(i + " boom"));
        assert !pzbutter.horde.Sched.guard.on : "five failures switch the scheduler off";
    }
}

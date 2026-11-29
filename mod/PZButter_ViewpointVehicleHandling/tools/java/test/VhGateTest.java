import vh.perf.*;

public class VhGateTest {
    public static void main(String[] args) throws Throwable {
        checkCounts();
        targetsResolve();
        dedupSkipsSame();
        dedupKeepAlive();
        dedupChanged();
        dedupPerVehicle();
        drawRepeat();
        drawRepeatOtherThread();
        uniformState();
        sleepHidesDriver();
        doorFilterCounts();
        doorNear();
        System.out.println("VhGateTest ok");
    }

    static void checkCounts() {
        Gate g = new Gate("t"); Check c = new Check(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        Gate g2 = new Gate("t2"); Check c2 = new Check(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    /** Every advised class and method exists in the installed target (0.2.19). */
    static void targetsResolve() throws Exception {
        int n = 0;
        for (Class<?> a : Patches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null) continue;
            Class<?> t = Gate.cls(p.className());
            boolean found = false;
            for (java.lang.reflect.Method m : t.getDeclaredMethods()) if (m.getName().equals(p.methodName())) found = true;
            assert found : p.className() + "." + p.methodName() + " missing in the target";
            n++;
        }
        assert n == 10 : "advice classes seen: " + n;
    }

    static void dedupSkipsSame() {
        Object car = new Object();
        assert "s1".equals(StateDedup.filter(car, "s1", 0));
        assert "s1".equals(StateDedup.filter(car, "s1", 60)) : "sent twice: the server's 70 ms accept window can drop the first";
        assert StateDedup.filter(car, "s1", 125) == null : "unchanged within the keep-alive";
        assert StateDedup.filter(car, "s1", 1999) == null;
    }

    static void dedupKeepAlive() {
        Object car = new Object();
        StateDedup.filter(car, "s1", 0);
        StateDedup.filter(car, "s1", 0);
        assert StateDedup.filter(car, "s1", 1000) == null;
        assert "s1".equals(StateDedup.filter(car, "s1", 2000)) : "keep-alive: a player coming into range gets the state";
        assert StateDedup.filter(car, "s1", 2125) == null : "the keep-alive counts from the last send";
        assert "s1".equals(StateDedup.filter(car, "s1", 1500)) : "time going backwards sends (never held back for the size of a clock step)";
    }

    static void dedupChanged() {
        Object car = new Object();
        StateDedup.filter(car, "s1", 0);
        assert "s2".equals(StateDedup.filter(car, "s2", 125)) : "changed state goes out at once";
        assert "s2".equals(StateDedup.filter(car, "s2", 250)) : "and once more";
        assert StateDedup.filter(car, "s2", 375) == null;
        assert "s1".equals(StateDedup.filter(car, "s1", 500)) : "compared with the last send, not any earlier one";
    }

    static void dedupPerVehicle() {
        Object a = new Object(), b = new Object();
        assert "same".equals(StateDedup.filter(a, "same", 0));
        assert "same".equals(StateDedup.filter(b, "same", 10)) : "two cars with equal strings are each sent";
        StateDedup.filter(a, "same", 60); StateDedup.filter(b, "same", 70);
        assert StateDedup.filter(a, "same", 125) == null && StateDedup.filter(b, "same", 135) == null;
    }

    /** A Viewpoint GlProgram's shape as far as C1 reads it: `values` holding the Uniforms cache (`floats`, `ints`). */
    public static class FakeUniforms { float[][] floats = new float[4][]; Integer[] ints = new Integer[2]; }
    public static class FakeProgram { FakeUniforms values = new FakeUniforms(); }

    static void drawRepeat() {
        Object p = new Object(), q = new Object();
        assert !DrawGate.repeat(p, true) : "nothing recorded yet";
        DrawGate.record(p, true);
        assert DrawGate.repeat(p, true) : "same program, zero after zero";
        assert !DrawGate.repeat(p, false) : "this draw is a vehicle draw";
        assert !DrawGate.repeat(q, true) : "other program";
        DrawGate.record(p, false);
        assert !DrawGate.repeat(p, true) : "after a vehicle draw the zeros must be written again";
        DrawGate.record(p, true);
        assert DrawGate.repeat(p, true);
    }

    static void drawRepeatOtherThread() throws Exception {
        Object p = new Object();
        DrawGate.record(p, true);
        boolean[] r = new boolean[1];
        Thread t = new Thread(() -> r[0] = DrawGate.repeat(p, true));
        t.start(); t.join();
        assert !r[0] : "the state belongs to the thread that recorded it";
        Thread v = new Thread(() -> DrawGate.record(p, false));
        v.start(); v.join();
        assert !DrawGate.repeat(p, true) : "another thread's vehicle draw may have written the uniforms: forget every record";
        int runs = 0;
        for (int i = 0; i < 3 * DrawGate.RECHECK; i++) if (!DrawGate.skipThis()) runs++;
        assert runs == 3 : "one checked call per RECHECK skips, got " + runs;
    }

    static void uniformState() throws Throwable {
        FakeProgram p = new FakeProgram();
        p.values.floats[1] = new float[] {0f};
        Object a = UniformState.capture(p);
        assert UniformState.same(a, UniformState.capture(p)) : "unchanged";
        p.values.floats[1][0] = 1f;
        assert !UniformState.same(a, UniformState.capture(p)) : "a value changed (the capture is a copy)";
        Object b = UniformState.capture(p);
        p.values.floats[2] = new float[] {0f};
        assert !UniformState.same(b, UniformState.capture(p)) : "a uniform set for the first time";
        Object c = UniformState.capture(p);
        p.values.ints[0] = 3;
        assert !UniformState.same(c, UniformState.capture(p)) : "an int uniform";
        assert UniformState.capture(new Object()) == null : "no Uniforms cache: unreadable";
    }

    /** C2: only the sleep scan's getDriver read, only with a driver present and the engine off. */
    static void sleepHidesDriver() {
        Object d = new Object();
        assert OccupiedSleep.hide(true, "getDriver", d, true) : "scan, driver, engine off, no input";
        assert !OccupiedSleep.hide(false, "getDriver", d, true) : "outside the scan window";
        assert !OccupiedSleep.hide(true, "getDriver", null, true) : "no driver: nothing to hide";
        assert !OccupiedSleep.hide(true, "getDriver", d, false) : "engine on (starting, running, stalling ...)";
        assert !OccupiedSleep.hide(true, "getSpeed", d, true) : "another call";
        assert !OccupiedSleep.hide(true, null, d, true);
        assert OccupiedSleep.neutral(0f, false, false, false, false) : "no steering, no pedal, no handbrake";
        assert !OccupiedSleep.neutral(0.3f, false, false, false, false) : "steering";
        assert !OccupiedSleep.neutral(0f, true, false, false, false) : "gas";
        assert !OccupiedSleep.neutral(0f, false, true, false, false) : "reverse";
        assert !OccupiedSleep.neutral(0f, false, false, true, false) : "brake";
        assert !OccupiedSleep.neutral(0f, false, false, false, true) : "handbrake key";
    }

    /** C4: the generation the vehicle mod reads moves unless every raw bump is a door far from all rigs. */
    static void doorFilterCounts() {
        DoorFilter f = new DoorFilter();
        assert f.read(10) == 10 : "first read passes through";
        assert f.read(10) == 10 : "no bump";
        f.event(false);
        assert f.read(11) == 10 : "one far door, one bump: unchanged";
        f.event(true);
        assert f.read(12) == 11 : "a near door: moves";
        assert f.read(13) == 12 : "a bump with no door seen: moves";
        f.event(false); f.event(false);
        assert f.read(14) == 13 : "two doors seen, one bump: not exact, moves";
        f.event(false);
        assert f.read(14) == 13 : "a door with no bump (Atmospherics did not count it): unchanged, like stock";
        assert f.read(0) == 14 : "a reset (raw goes back): moves";
        f.event(false); f.event(false);
        assert f.read(2) == 14 : "two far doors, two bumps: unchanged";
    }

    static void doorNear() {
        double[] cars = {100, 100, 500, 500};
        assert DoorFilter.near(120, 90, cars) : "inside the window and its recentre slack";
        assert DoorFilter.near(134, 100, cars) : "edge";
        assert !DoorFilter.near(135, 100, cars) : "outside";
        assert DoorFilter.near(510, 480, cars) : "second rig";
        assert !DoorFilter.near(300, 300, new double[0]) : "no rigs: nothing to rebuild";
    }
}

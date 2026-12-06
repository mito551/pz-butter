package pzbutter;


final class VhGateTest {
    static void run() throws Exception {
        try { runAll(); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new RuntimeException(t); }
    }

    private static void runAll() throws Throwable {
        VhGateConfig.CFG.resetForTest();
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
        AddonGate g = new AddonGate(VhGateConfig.CFG, "t"); AddonCheck c = new AddonCheck(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        AddonGate g2 = new AddonGate(VhGateConfig.CFG, "t2"); AddonCheck c2 = new AddonCheck(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    /** Every advised class and method exists in the installed target (0.2.19). */
    static void targetsResolve() throws Exception {
        try { AddonGate.cls("wt.immersive.WeatherLink"); }
        catch (ClassNotFoundException e) { System.out.println("[VhGateTest] targetsResolve skipped: the target jar is not on the class path"); return; }
        int n = 0;
        for (Class<?> a : VhPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = a.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p == null) continue;
            Class<?> t = AddonGate.cls(p.className());
            boolean found = false;
            for (java.lang.reflect.Method m : t.getDeclaredMethods()) if (m.getName().equals(p.methodName())) found = true;
            assert found : p.className() + "." + p.methodName() + " missing in the target";
            n++;
        }
        assert n == 10 : "advice classes seen: " + n;
    }

    static void dedupSkipsSame() {
        Object car = new Object();
        assert "s1".equals(VhStateDedup.filter(car, "s1", 0));
        assert "s1".equals(VhStateDedup.filter(car, "s1", 60)) : "sent twice: the server's 70 ms accept window can drop the first";
        assert VhStateDedup.filter(car, "s1", 125) == null : "unchanged within the keep-alive";
        assert VhStateDedup.filter(car, "s1", 1999) == null;
    }

    static void dedupKeepAlive() {
        Object car = new Object();
        VhStateDedup.filter(car, "s1", 0);
        VhStateDedup.filter(car, "s1", 0);
        assert VhStateDedup.filter(car, "s1", 1000) == null;
        assert "s1".equals(VhStateDedup.filter(car, "s1", 2000)) : "keep-alive: a player coming into range gets the state";
        assert VhStateDedup.filter(car, "s1", 2125) == null : "the keep-alive counts from the last send";
        assert "s1".equals(VhStateDedup.filter(car, "s1", 1500)) : "time going backwards sends (never held back for the size of a clock step)";
    }

    static void dedupChanged() {
        Object car = new Object();
        VhStateDedup.filter(car, "s1", 0);
        assert "s2".equals(VhStateDedup.filter(car, "s2", 125)) : "changed state goes out at once";
        assert "s2".equals(VhStateDedup.filter(car, "s2", 250)) : "and once more";
        assert VhStateDedup.filter(car, "s2", 375) == null;
        assert "s1".equals(VhStateDedup.filter(car, "s1", 500)) : "compared with the last send, not any earlier one";
    }

    static void dedupPerVehicle() {
        Object a = new Object(), b = new Object();
        assert "same".equals(VhStateDedup.filter(a, "same", 0));
        assert "same".equals(VhStateDedup.filter(b, "same", 10)) : "two cars with equal strings are each sent";
        VhStateDedup.filter(a, "same", 60); VhStateDedup.filter(b, "same", 70);
        assert VhStateDedup.filter(a, "same", 125) == null && VhStateDedup.filter(b, "same", 135) == null;
    }

    /** A Viewpoint GlProgram's shape as far as C1 reads it: `values` holding the Uniforms cache (`floats`, `ints`). */
    public static class FakeUniforms { float[][] floats = new float[4][]; Integer[] ints = new Integer[2]; }
    public static class FakeProgram { FakeUniforms values = new FakeUniforms(); }

    static void drawRepeat() {
        Object p = new Object(), q = new Object();
        assert !VhDrawGate.repeat(p, true) : "nothing recorded yet";
        VhDrawGate.record(p, true);
        assert VhDrawGate.repeat(p, true) : "same program, zero after zero";
        assert !VhDrawGate.repeat(p, false) : "this draw is a vehicle draw";
        assert !VhDrawGate.repeat(q, true) : "other program";
        VhDrawGate.record(p, false);
        assert !VhDrawGate.repeat(p, true) : "after a vehicle draw the zeros must be written again";
        VhDrawGate.record(p, true);
        assert VhDrawGate.repeat(p, true);
    }

    static void drawRepeatOtherThread() throws Exception {
        Object p = new Object();
        VhDrawGate.record(p, true);
        boolean[] r = new boolean[1];
        Thread t = new Thread(() -> r[0] = VhDrawGate.repeat(p, true));
        t.start(); t.join();
        assert !r[0] : "the state belongs to the thread that recorded it";
        Thread v = new Thread(() -> VhDrawGate.record(p, false));
        v.start(); v.join();
        assert !VhDrawGate.repeat(p, true) : "another thread's vehicle draw may have written the uniforms: forget every record";
        int runs = 0;
        for (int i = 0; i < 3 * VhDrawGate.RECHECK; i++) if (!VhDrawGate.skipThis()) runs++;
        assert runs == 3 : "one checked call per RECHECK skips, got " + runs;
    }

    static void uniformState() throws Throwable {
        FakeProgram p = new FakeProgram();
        p.values.floats[1] = new float[] {0f};
        Object a = VhUniformState.capture(p);
        assert VhUniformState.same(a, VhUniformState.capture(p)) : "unchanged";
        p.values.floats[1][0] = 1f;
        assert !VhUniformState.same(a, VhUniformState.capture(p)) : "a value changed (the capture is a copy)";
        Object b = VhUniformState.capture(p);
        p.values.floats[2] = new float[] {0f};
        assert !VhUniformState.same(b, VhUniformState.capture(p)) : "a uniform set for the first time";
        Object c = VhUniformState.capture(p);
        p.values.ints[0] = 3;
        assert !VhUniformState.same(c, VhUniformState.capture(p)) : "an int uniform";
        assert VhUniformState.capture(new Object()) == null : "no Uniforms cache: unreadable";
    }

    /** C2: only the sleep scan's getDriver read, only with a driver present and the engine off. */
    static void sleepHidesDriver() {
        Object d = new Object();
        assert VhOccupiedSleep.hide(true, "getDriver", d, true) : "scan, driver, engine off, no input";
        assert !VhOccupiedSleep.hide(false, "getDriver", d, true) : "outside the scan window";
        assert !VhOccupiedSleep.hide(true, "getDriver", null, true) : "no driver: nothing to hide";
        assert !VhOccupiedSleep.hide(true, "getDriver", d, false) : "engine on (starting, running, stalling ...)";
        assert !VhOccupiedSleep.hide(true, "getSpeed", d, true) : "another call";
        assert !VhOccupiedSleep.hide(true, null, d, true);
        assert VhOccupiedSleep.neutral(0f, false, false, false, false) : "no steering, no pedal, no handbrake";
        assert !VhOccupiedSleep.neutral(0.3f, false, false, false, false) : "steering";
        assert !VhOccupiedSleep.neutral(0f, true, false, false, false) : "gas";
        assert !VhOccupiedSleep.neutral(0f, false, true, false, false) : "reverse";
        assert !VhOccupiedSleep.neutral(0f, false, false, true, false) : "brake";
        assert !VhOccupiedSleep.neutral(0f, false, false, false, true) : "handbrake key";
    }

    /** C4: the generation the vehicle mod reads moves unless every raw bump is a door far from all rigs. */
    static void doorFilterCounts() {
        VhDoorFilter f = new VhDoorFilter();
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
        assert VhDoorFilter.near(120, 90, cars) : "inside the window and its recentre slack";
        assert VhDoorFilter.near(134, 100, cars) : "edge";
        assert !VhDoorFilter.near(135, 100, cars) : "outside";
        assert VhDoorFilter.near(510, 480, cars) : "second rig";
        assert !VhDoorFilter.near(300, 300, new double[0]) : "no rigs: nothing to rebuild";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VHJAR", ""); }
}

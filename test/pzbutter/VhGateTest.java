package pzbutter;


final class VhGateTest {
    static void run() throws Exception {
        try { runAll(); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new RuntimeException(t); }
    }

    private static void runAll() throws Throwable {
        wedged();
        Addons.VH.resetForTest();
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
        AddonGate g = new AddonGate(Addons.VH, "t"); AddonCheck c = new AddonCheck(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        AddonGate g2 = new AddonGate(Addons.VH, "t2"); AddonCheck c2 = new AddonCheck(g2, 3);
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
        assert "s1".equals(VhState.Dedup.filter(car, "s1", 0));
        assert "s1".equals(VhState.Dedup.filter(car, "s1", 60)) : "sent twice: the server's 70 ms accept window can drop the first";
        assert VhState.Dedup.filter(car, "s1", 125) == null : "unchanged within the keep-alive";
        assert VhState.Dedup.filter(car, "s1", 1999) == null;
    }

    static void dedupKeepAlive() {
        Object car = new Object();
        VhState.Dedup.filter(car, "s1", 0);
        VhState.Dedup.filter(car, "s1", 0);
        assert VhState.Dedup.filter(car, "s1", 1000) == null;
        assert "s1".equals(VhState.Dedup.filter(car, "s1", 2000)) : "keep-alive: a player coming into range gets the state";
        assert VhState.Dedup.filter(car, "s1", 2125) == null : "the keep-alive counts from the last send";
        assert "s1".equals(VhState.Dedup.filter(car, "s1", 1500)) : "time going backwards sends (never held back for the size of a clock step)";
    }

    static void dedupChanged() {
        Object car = new Object();
        VhState.Dedup.filter(car, "s1", 0);
        assert "s2".equals(VhState.Dedup.filter(car, "s2", 125)) : "changed state goes out at once";
        assert "s2".equals(VhState.Dedup.filter(car, "s2", 250)) : "and once more";
        assert VhState.Dedup.filter(car, "s2", 375) == null;
        assert "s1".equals(VhState.Dedup.filter(car, "s1", 500)) : "compared with the last send, not any earlier one";
    }

    static void dedupPerVehicle() {
        Object a = new Object(), b = new Object();
        assert "same".equals(VhState.Dedup.filter(a, "same", 0));
        assert "same".equals(VhState.Dedup.filter(b, "same", 10)) : "two cars with equal strings are each sent";
        VhState.Dedup.filter(a, "same", 60); VhState.Dedup.filter(b, "same", 70);
        assert VhState.Dedup.filter(a, "same", 125) == null && VhState.Dedup.filter(b, "same", 135) == null;
    }

    /** A Viewpoint GlProgram's shape as far as C1 reads it: `values` holding the Uniforms cache (`floats`, `ints`). */
    public static class FakeUniforms { float[][] floats = new float[4][]; Integer[] ints = new Integer[2]; }
    public static class FakeProgram { FakeUniforms values = new FakeUniforms(); }

    static void drawRepeat() {
        Object p = new Object(), q = new Object();
        assert !VhState.DrawGate.repeat(p, true) : "nothing recorded yet";
        VhState.DrawGate.record(p, true);
        assert VhState.DrawGate.repeat(p, true) : "same program, zero after zero";
        assert !VhState.DrawGate.repeat(p, false) : "this draw is a vehicle draw";
        assert !VhState.DrawGate.repeat(q, true) : "other program";
        VhState.DrawGate.record(p, false);
        assert !VhState.DrawGate.repeat(p, true) : "after a vehicle draw the zeros must be written again";
        VhState.DrawGate.record(p, true);
        assert VhState.DrawGate.repeat(p, true);
    }

    static void drawRepeatOtherThread() throws Exception {
        Object p = new Object();
        VhState.DrawGate.record(p, true);
        boolean[] r = new boolean[1];
        Thread t = new Thread(() -> r[0] = VhState.DrawGate.repeat(p, true));
        t.start(); t.join();
        assert !r[0] : "the state belongs to the thread that recorded it";
        Thread v = new Thread(() -> VhState.DrawGate.record(p, false));
        v.start(); v.join();
        assert !VhState.DrawGate.repeat(p, true) : "another thread's vehicle draw may have written the uniforms: forget every record";
        int runs = 0;
        for (int i = 0; i < 3 * VhState.DrawGate.RECHECK; i++) if (!VhState.DrawGate.skipThis()) runs++;
        assert runs == 3 : "one checked call per RECHECK skips, got " + runs;
    }

    static void uniformState() throws Throwable {
        FakeProgram p = new FakeProgram();
        p.values.floats[1] = new float[] {0f};
        Object a = VhState.UniformState.capture(p);
        assert VhState.UniformState.same(a, VhState.UniformState.capture(p)) : "unchanged";
        p.values.floats[1][0] = 1f;
        assert !VhState.UniformState.same(a, VhState.UniformState.capture(p)) : "a value changed (the capture is a copy)";
        Object b = VhState.UniformState.capture(p);
        p.values.floats[2] = new float[] {0f};
        assert !VhState.UniformState.same(b, VhState.UniformState.capture(p)) : "a uniform set for the first time";
        Object c = VhState.UniformState.capture(p);
        p.values.ints[0] = 3;
        assert !VhState.UniformState.same(c, VhState.UniformState.capture(p)) : "an int uniform";
        assert VhState.UniformState.capture(new Object()) == null : "no Uniforms cache: unreadable";
    }

    /** C2: only the sleep scan's getDriver read, only with a driver present and the engine off. */
    static void sleepHidesDriver() {
        Object d = new Object();
        assert VhState.OccupiedSleep.hide(true, "getDriver", d, true) : "scan, driver, engine off, no input";
        assert !VhState.OccupiedSleep.hide(false, "getDriver", d, true) : "outside the scan window";
        assert !VhState.OccupiedSleep.hide(true, "getDriver", null, true) : "no driver: nothing to hide";
        assert !VhState.OccupiedSleep.hide(true, "getDriver", d, false) : "engine on (starting, running, stalling ...)";
        assert !VhState.OccupiedSleep.hide(true, "getSpeed", d, true) : "another call";
        assert !VhState.OccupiedSleep.hide(true, null, d, true);
        assert VhState.OccupiedSleep.neutral(0f, false, false, false, false) : "no steering, no pedal, no handbrake";
        assert !VhState.OccupiedSleep.neutral(0.3f, false, false, false, false) : "steering";
        assert !VhState.OccupiedSleep.neutral(0f, true, false, false, false) : "gas";
        assert !VhState.OccupiedSleep.neutral(0f, false, true, false, false) : "reverse";
        assert !VhState.OccupiedSleep.neutral(0f, false, false, true, false) : "brake";
        assert !VhState.OccupiedSleep.neutral(0f, false, false, false, true) : "handbrake key";
        var st = zombie.vehicles.BaseVehicle.engineStateTypes.class;
        for (var e : st.getEnumConstants()) {
            boolean settled = e.name().equals("Idle") || e.name().equals("Running");
            assert VhState.OccupiedSleep.engineSettled(e) == settled : "engine state " + e;
        }
        assert VhState.OccupiedSleep.parked(0f) && VhState.OccupiedSleep.parked(-0.9f) && !VhState.OccupiedSleep.parked(1f) && !VhState.OccupiedSleep.parked(12f) : "parked is under 1 km/h either way";
    }

    /** C4: the generation the vehicle mod reads moves unless every raw bump is a door far from all rigs. */
    static void doorFilterCounts() {
        VhState.DoorFilter f = new VhState.DoorFilter();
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
        assert VhState.DoorFilter.near(120, 90, cars) : "inside the window and its recentre slack";
        assert VhState.DoorFilter.near(134, 100, cars) : "edge";
        assert !VhState.DoorFilter.near(135, 100, cars) : "outside";
        assert VhState.DoorFilter.near(510, 480, cars) : "second rig";
        assert !VhState.DoorFilter.near(300, 300, new double[0]) : "no rigs: nothing to rebuild";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VHJAR", ""); }

    /** C-481: only a car that stays in its box counts as wedged. */
    static void wedged() {
        var r = new java.util.Random(481);
        double[] at = {5, 1, 7, 6, 1, 7}, door = {5.5, 1, 7};
        var s = new VhState.Wedged.Still();
        for (int i = 0; i <= 10; i++) {   // the first look only takes the places
            double[] a = at.clone(), d = door.clone();
            for (int k = 0; k < a.length; k++) a[k] += (r.nextDouble() - 0.5) * 0.018;
            assert s.look(java.util.List.of(a, d)) == (i == 10) : "trembling, look " + i;
        }
        assert s.look(java.util.List.of(at.clone(), door.clone())) : "and as long as it stays";
        assert !s.look(java.util.List.of(at.clone())) && s.looks == 0 : "a door came off";
        s = new VhState.Wedged.Still();
        for (int i = 0; i < 60; i++) { at[3] += 0.003; assert !s.look(java.util.List.of(at)) : "a node that creeps 3 mm a second"; }
        s = new VhState.Wedged.Still();
        for (int i = 0; i < 30; i++) assert !s.look(java.util.List.of(new double[] {i % 2 * 0.05})) : "swings by 5 cm";
        s = new VhState.Wedged.Still();
        for (int i = 0; i < 30; i++) assert !s.look(java.util.List.of(new double[] {Double.NaN})) : "broken numbers";
    }
}

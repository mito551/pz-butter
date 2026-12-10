package pzbutter;


final class AtmGateTest {
    static void run() throws Exception {
        Addons.ATM.resetForTest();
        checkCounts();
        frameAdvances();
        uniformOncePerFrame();
        uniformOnceNewFrame();
        snowColourWetNeverSkipped();
        p1OverloadsStrict();
        wetAskedAgainEachFrame();
        captureSkipsSameKey();
        captureRunsOnTick();
        captureRunsOnCell();
        captureRunsOnEpoch();
        captureRespectsOutsideWrite();
        driftSkipsSameInputs();
        driftRunsAfter2s();
        driftRunsOnSwitchAndSampler();
        gateLinesNameTheVersionOnlyWhenItFits();
        driftRunsOnWind();
        tickRateHalvesAt60();
        tickRate30AtOtherRates();
        typeCacheHit();
        actorsEarlyOutTable();
        animCondPredicts();
        System.out.println("AtmGateTest ok");
    }

    static void checkCounts() {
        AddonGate g = new AddonGate(Addons.ATM, "t"); AddonCheck c = new AddonCheck(g, 3);
        c.observe(true); c.observe(true); assert !c.proven();
        c.observe(true); assert c.proven();
        AddonGate g2 = new AddonGate(Addons.ATM, "t2"); AddonCheck c2 = new AddonCheck(g2, 3);
        c2.observe(true); c2.observe(false); assert !g2.on : "mismatch switches the item off";
        assert !c2.proven();
    }

    static void frameAdvances() {
        long a = AtmGates.Frame.no; AtmGates.Frame.next(); assert AtmGates.Frame.no == a + 1;
    }

    static void uniformOncePerFrame() {
        Object p = new Object();
        assert !AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, p, 5);
        assert AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, p, 5) : "second bind in the same frame";
        assert !AtmGates.UniformOnce.seen(AtmGates.UniformOnce.TREES, p, 5) : "separate slots";
        assert !AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, new Object(), 5) : "other program";
    }

    static void uniformOnceNewFrame() {
        Object p = new Object();
        assert !AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, p, 5);
        assert !AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, p, 6) : "new frame uploads again";
        assert AtmGates.UniformOnce.seen(AtmGates.UniformOnce.CLOUDS, p, 6);
    }

    public static final class Prog {
        boolean wet;
        Prog(boolean wet) { this.wet = wet; }
        public boolean has(String u) { return wet && u.equals("uImmersiveWet"); }
    }

    static final class Hidden { public boolean has(String u) { return false; } }

    static void snowColourWetNeverSkipped() {
        AtmGates.UniformOnce.gate.on = true;
        Prog wet = new Prog(true);
        for (int i = 0; i < 3; i++) assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, wet, 9) : "wet program binds texture units";
        Prog dry = new Prog(false);
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, dry, 9);
        assert AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, dry, 9) : "dry program: once per frame";
        Hidden h = new Hidden();
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, h, 9);
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, h, 9) : "has() not reachable: treated as wet";
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.CLOUDS, null, 9) : "no program";
        AtmGates.UniformOnce.gate.on = false;
        Object p = new Object();
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.CLOUDS, p, 10);
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.CLOUDS, p, 10) : "held: stock";
    }

    /** SnowLighting.use(Object) and SnowColour.use(Object) call the 2-argument overload: an advice on both would record the
     * program in the outer call and skip the inner, real upload. strictMatch with the full argument list picks the 2-argument one. */
    static void p1OverloadsStrict() throws Exception {
        for (Class<?> c : new Class<?>[]{AtmPatches.LightingUse.class, AtmPatches.ColourUse.class, AtmPatches.FoliageUse.class, AtmPatches.TreesUse.class}) {
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert p.strictMatch() : c;
            java.lang.reflect.Method m = c.getMethod("enter", Object.class, Object.class);
            assert m != null;
        }
    }

    static void captureSkipsSameKey() {
        AtmGates.CaptureGate.gate.on = true;
        assert !AtmGates.CaptureGate.skip(7, 1, 2, 3, 100) : "nothing captured yet";
        AtmGates.CaptureGate.ran(7, 1, 2, 3, 100);
        assert AtmGates.CaptureGate.skip(7, 1, 2, 3, 100);
        AtmGates.CaptureGate.gate.on = false;
        assert !AtmGates.CaptureGate.skip(7, 1, 2, 3, 100) : "held: stock";
    }

    static void captureRunsOnTick() {
        AtmGates.CaptureGate.gate.on = true;
        AtmGates.CaptureGate.ran(7, 1, 2, 3, 100);
        assert !AtmGates.CaptureGate.skip(8, 1, 2, 3, 100);
    }

    static void captureRunsOnCell() {
        AtmGates.CaptureGate.ran(7, 1, 2, 3, 100);
        assert !AtmGates.CaptureGate.skip(7, 2, 2, 3, 100);
        assert !AtmGates.CaptureGate.skip(7, 1, 3, 3, 100);
    }

    /** The original's own gate also recaptures when Main.epoch changes. */
    static void captureRunsOnEpoch() {
        AtmGates.CaptureGate.ran(7, 1, 2, 3, 100);
        assert !AtmGates.CaptureGate.skip(7, 1, 2, 4, 100);
    }

    /** Renderer.drawRoofs writes capturedFrame to force a recapture. */
    static void captureRespectsOutsideWrite() {
        AtmGates.CaptureGate.ran(7, 1, 2, 3, 100);
        assert !AtmGates.CaptureGate.skip(7, 1, 2, 3, -1);
        AtmGates.CaptureGate.gate.on = false;
    }

    static void driftSkipsSameInputs() {
        AtmGates.DriftGate.gate.on = true;
        Object d = new Object();
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, null, 1000) : "never built";
        AtmGates.DriftGate.ran(d, 1, 2, 3, 40, true, null, 1000);
        assert AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, null, 1500);
        assert !AtmGates.DriftGate.skip(new Object(), 1, 2, 3, 40, true, null, 1500) : "other drifts object";
        assert !AtmGates.DriftGate.skip(d, 1, 3, 3, 40, true, null, 1500) : "cell";
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 41, true, null, 1500) : "depth";
        AtmGates.DriftGate.gate.on = false;
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, null, 1500) : "held: stock";
    }

    /** rebuild reads Settings.enabled[2] and the static ground sampler: a change in either must rebuild at once. */
    static void driftRunsOnSwitchAndSampler() {
        AtmGates.DriftGate.gate.on = true;
        Object d = new Object(), ground = new Object();
        AtmGates.DriftGate.ran(d, 1, 2, 3, 40, true, ground, 1000);
        assert AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, ground, 1100);
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 40, false, ground, 1100) : "drift setting switched";
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, new Object(), 1100) : "another ground sampler";
        AtmGates.DriftGate.gate.on = false;
    }

    /** A mismatch is not a version problem: only lookup and failure lines name the expected target version. */
    static void gateLinesNameTheVersionOnlyWhenItFits() {
        var was = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buf, true));
        try { new AddonGate(Addons.ATM, "a").off("mismatch after 3 calls"); new AddonGate(Addons.ATM, "b").off("lookup: x"); } finally { System.setOut(was); }
        String[] lines = buf.toString().split("\\R");
        assert !lines[0].contains("expected") : lines[0];
        assert lines[1].contains("(target 0.2.19 expected)") : lines[1];
    }

    static void driftRunsAfter2s() {
        AtmGates.DriftGate.gate.on = true;
        Object d = new Object();
        AtmGates.DriftGate.ran(d, 1, 2, 3, 40, true, null, 1000);
        assert AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, null, 2999);
        assert !AtmGates.DriftGate.skip(d, 1, 2, 3, 40, true, null, 3000);
        AtmGates.DriftGate.gate.on = false;
    }

    static void driftRunsOnWind() {
        int a = AtmGates.DriftGate.windKey((float) Math.cos(Math.toRadians(30)) * 5, (float) Math.sin(Math.toRadians(30)) * 5, 5);
        int b = AtmGates.DriftGate.windKey((float) Math.cos(Math.toRadians(40)) * 5, (float) Math.sin(Math.toRadians(40)) * 5, 5);
        int c = AtmGates.DriftGate.windKey((float) Math.cos(Math.toRadians(31)) * 5, (float) Math.sin(Math.toRadians(31)) * 5, 5);
        assert a == 3 && b == 4 && a == c : a + " " + b + " " + c;
        assert AtmGates.DriftGate.windKey(5, 0, 0.5f) != AtmGates.DriftGate.windKey(5, 0, 5) : "calm (wind <= 1) is its own key: rebuild only shapes drifts above it";
        AtmGates.DriftGate.gate.on = true;
        Object d = new Object();
        AtmGates.DriftGate.ran(d, 1, 2, a, 40, true, null, 1000);
        assert !AtmGates.DriftGate.skip(d, 1, 2, b, 40, true, null, 1100);
        AtmGates.DriftGate.gate.on = false;
    }

    static void tickRateHalvesAt60() {
        AtmGates.TickRate.gate.on = true;
        AtmGates.TickRate.reset();
        int ran = 0;
        for (int i = 0; i < 60; i++) {
            boolean skip = AtmGates.TickRate.skip(i * 16_700_000L);
            if (i > 0) assert skip == (i % 2 == 1) : "tick " + i;
            if (!skip) ran++;
        }
        assert ran == 30 : ran;
        AtmGates.TickRate.gate.on = false;
        assert !AtmGates.TickRate.skip(0) && !AtmGates.TickRate.skip(1) : "held: stock";
    }

    /** About 30 runs per second at any frame rate above 30, and every tick below it. */
    static void tickRate30AtOtherRates() {
        AtmGates.TickRate.gate.on = true;
        for (double fps : new double[]{45, 59.5, 75, 120, 144, 240}) {
            AtmGates.TickRate.reset();
            long dt = (long) (1e9 / fps);
            int ran = 0;
            for (int i = 0; i < (int) fps * 4; i++) if (!AtmGates.TickRate.skip(i * dt)) ran++;
            assert ran >= 118 && ran <= 122 : fps + " fps: " + ran + " runs in 4 s";
        }
        AtmGates.TickRate.reset();
        for (int i = 0; i < 50; i++) assert !AtmGates.TickRate.skip(i * 40_000_000L) : "25 fps: every tick";
        AtmGates.TickRate.gate.on = false;
    }

    static void typeCacheHit() {
        AtmGates.TypeCache c = new AtmGates.TypeCache("t");
        c.put("a", String.class);
        assert c.get("a") == String.class;
        assert c.get("b") == null;
        assert c.get(null) == null : "a null name is never cached";
        c.put(null, String.class);
        c.put("n", null);
        assert c.get("n") == null;
        assert AtmGates.TypeCache.TOP != AtmGates.TypeCache.WORLD && AtmGates.TypeCache.TOP.gate.on : "not held";
    }

    /** The original's own tests before its early return (capture offsets 11-51): any false one returns without effect. */
    static void actorsEarlyOutTable() {
        String z = "zombie.characters.IsoZombie";
        assert !AtmGates.ActorsEarlyOut.skip(true, true, z, "LAST") : "all hold: the original works";
        assert AtmGates.ActorsEarlyOut.skip(false, true, z, "LAST") : "flag argument";
        assert AtmGates.ActorsEarlyOut.skip(true, false, z, "LAST") : "not active";
        assert AtmGates.ActorsEarlyOut.skip(true, true, null, "LAST") : "no character";
        assert AtmGates.ActorsEarlyOut.skip(true, true, "zombie.characters.IsoPlayer", "LAST") : "not a zombie";
        assert AtmGates.ActorsEarlyOut.skip(true, true, "zombie.characters.IsoZombieSub", "LAST") : "exact class name only";
        assert AtmGates.ActorsEarlyOut.skip(true, true, z, "FIRST") : "tag";
        assert AtmGates.ActorsEarlyOut.skip(true, true, z, null) : "null tag is \"null\"";
    }

    /** animationBush is false for anything that is not an IsoPlayer, so the original then returns its third argument. */
    static void animCondPredicts() {
        assert AtmGates.AnimCond.predictsUnchanged(false) : "zombie or other non-player";
        assert !AtmGates.AnimCond.predictsUnchanged(true) : "player: the original decides";
        assert !AtmGates.AnimCond.gate.on : "held";
    }

    /** GlProgram.relinkAll relinks the same objects in place: a program can turn wet, so the answer is not kept across frames. */
    static void wetAskedAgainEachFrame() {
        AtmGates.UniformOnce.gate.on = true;
        Prog p = new Prog(false);
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, p, 20);
        assert AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, p, 20) : "dry: once per frame";
        p.wet = true;
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, p, 21);
        assert !AtmGates.UniformOnce.skip(AtmGates.UniformOnce.COLOUR, p, 21) : "relinked wet: every bind again";
        AtmGates.UniformOnce.gate.on = false;
    }

    private static String jarArg() { return System.getenv().getOrDefault("ATMJAR", ""); }
}

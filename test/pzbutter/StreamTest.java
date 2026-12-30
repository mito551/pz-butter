package pzbutter;

/** Plan 10a checks (streaming and vehicles). Run from SelfTest.main. */
final class StreamTest {
    private StreamTest() {}

    static void run() throws Exception {
        try { runAll(); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new Exception(t); }
    }

    /** A square for the pair memo: coordinates, whether it is a stair or slope, and the three result matrices. */
    private static final class Sq {
        final int x, y, z; boolean uneven; final int[] bits = new int[3];
        Sq(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    }

    /** handoffPairMemo: a direction computed in this window is skipped until a square of its box recalculates. */
    static void pairMemo() {
        var world = new java.util.HashMap<String, Sq>();
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 2; z++) world.put(x + "," + y + "," + z, new Sq(x, y, z));
        java.util.function.BiFunction<Integer, Integer, Sq> at = (x, y) -> world.get(x + "," + y + ",0");
        var was = PairMemo.squares;
        boolean on = PairMemo.guard.on, check = PairMemo.check.on;
        Object getter = new Object();
        try {
            PairMemo.squares = new PairMemo.Squares() {
                public int x(Object s) { return ((Sq) s).x; }
                public int y(Object s) { return ((Sq) s).y; }
                public int z(Object s) { return ((Sq) s).z; }
                public boolean uneven(Object s) { return ((Sq) s).uneven; }
                public Object at(Object g, int x, int y, int z) { return world.get(x + "," + y + "," + z); }
                public void bits(Object s, int[] out, int from) { System.arraycopy(((Sq) s).bits, 0, out, from, 3); }
            };
            PairMemo.reset();
            PairMemo.guard.on = true;
            PairMemo.check.on = false;
            PairMemo.ready = true;
            Sq a = at.apply(1, 1), b = at.apply(2, 2), across = at.apply(2, 1), far = at.apply(3, 3);
            assert !pair(a, b, getter, true) : "outside a window nothing is skipped";
            PairMemo.enter();
            assert !pair(a, b, getter, true) : "first time computes";
            assert pair(a, b, getter, true) && pair(b, a, getter, true) : "both directions are known, from either side";
            PairMemo.recalculated(far);
            assert pair(a, b, getter, true) : "a square outside the box changes nothing";
            PairMemo.recalculated(across);
            assert !pair(a, b, getter, true) : "a square between a diagonal pair recalculated: compute again";
            assert pair(a, b, getter, true) : "and remember again";
            PairMemo.recalculated(new Sq(a.x, a.y, a.z - 1));
            assert !pair(a, b, getter, true) : "the square below an end recalculated: compute again";
            assert pair(a, b, getter, true) : "remembered once more";
            Sq c = at.apply(0, 0), d = at.apply(1, 0);
            assert !pair(c, d, getter, false) && pair(c, d, getter, false) : "one direction";
            assert !pair(d, c, getter, false) : "the other direction was never computed";
            assert pair(c, d, getter, true) : "now both are";
            Sq e = at.apply(0, 2), f = at.apply(0, 3);
            f.uneven = true;
            assert !pair(e, f, getter, true) && !pair(e, f, getter, true) : "stairs and slopes are never remembered";
            assert !pair(a, b, new Object(), true) : "another getter sees another world";
            PairMemo.exit();
            PairMemo.enter();
            assert !pair(a, b, getter, true) : "a new window knows nothing";
            var other = new boolean[1];
            var t = new Thread(() -> other[0] = pair(a, b, getter, true));
            t.start();
            try { t.join(); } catch (InterruptedException x) { throw new AssertionError(x); }
            assert !other[0] : "another thread has no window";
            // the check never skips; it computes and compares
            PairMemo.check.on = true;
            PairMemo.guard.on = false;
            long checked = PairMemo.checked, differ = PairMemo.differ;
            assert !pair(a, b, getter, true) : "check mode computes";
            assert PairMemo.checked == checked + 1 && PairMemo.differ == differ : "same bits";
            assert !PairMemo.begin(a, b, getter, true);
            b.bits[1] ^= 4;   // the recomputation gave another answer
            PairMemo.end(a, b, getter, true);
            assert PairMemo.differ == differ + 1 : "a changed bit is reported";
            PairMemo.exit();
        } finally { PairMemo.squares = was; PairMemo.reset(); PairMemo.guard.on = on; PairMemo.check.on = check; PairMemo.ready = null; }
    }

    /** BorderBits: the game's own calculations run on stand-ins built from copies, and a copy that no longer matches is refused. */
    static void borderBits() throws Exception {
        var j = new BorderBits.Job(-1, -1, -1, 3);   // chunk 0,0, level 0 only, with the empty levels around it
        var floor = new zombie.core.properties.PropertyContainer();
        floor.set(zombie.iso.SpriteDetails.IsoFlagType.solidfloor);
        var wall = new zombie.core.properties.PropertyContainer();
        wall.set(zombie.iso.SpriteDetails.IsoFlagType.solidfloor);
        wall.set(zombie.iso.SpriteDetails.IsoFlagType.collideW);
        var f1 = Game.field(zombie.core.properties.PropertyContainer.class, "spriteFlags1", long.class);
        var f2 = Game.field(zombie.core.properties.PropertyContainer.class, "spriteFlags2", long.class);
        int walled = j.index(0, 3, 0), stairs = j.index(0, 6, 0);
        for (int x = -1; x <= 8; x++) for (int y = -1; y <= 8; y++) {
            int i = j.index(x, y, 0);
            if (!BorderBits.copied(x + 1, y + 1)) continue;
            var p = i == walled ? wall : floor;
            j.real[i] = new Object();
            j.flags1[i] = (long) f1.get(p);
            j.flags2[i] = (long) f2.get(p);
            j.surface[i] = 1;   // worked out: no surface, no slope
            j.floor[i] = true;
        }
        j.types[stairs] = 1L << zombie.iso.SpriteDetails.IsoObjectType.stairsTW.index();
        BorderBits.compute(j);
        assert j.done;
        int west = BorderBits.direction(-1, 0, 0), known = 0x40;
        int open = j.bits[j.index(0, 1, 0) * 27 + west], blocked = j.bits[walled * 27 + west];
        assert (open & known) != 0 && (open & 1) == 0 && (open & 8) == 0 : "open edge: " + open;
        assert (blocked & known) != 0 && (blocked & 1) != 0 && (blocked & 8) != 0 : "a wall on the west side collides both ways: " + blocked;
        assert (j.bits[j.index(0, 6, 0) * 27 + west] & known) == 0 : "no result next to stairs";
        assert (j.bits[j.index(0, 1, 0) * 27 + BorderBits.direction(1, 0, 0)] & known) == 0 : "a pair inside the chunk is not computed";
        assert (j.bits[j.index(3, 3, 0) * 27 + west] & known) == 0 : "an inner square is no edge square";

        // the join's comparison, on a real IsoGridSquare object: equal as copied; refused once anything it was copied from changes
        var live = BorderBits.Shadows.make(j, walled);
        var copy = new BorderBits.Job(-1, -1, -1, 3);
        BorderBits.read(copy, walled, live);
        assert BorderBits.same(copy, walled, live) : "unchanged";
        assert copy.flags1[walled] == j.flags1[walled] && copy.flags2[walled] == j.flags2[walled] && copy.floor[walled] : "read back what was set";
        assert !BorderBits.same(copy, walled, BorderBits.Shadows.make(j, walled)) : "another object at the same place";
        assert !BorderBits.same(copy, walled, null) : "gone";
        live.propertiesDirty = true;
        // C-551: the game leaves this flag on for every square of a loaded or waiting chunk; refusing it refused every pair
        assert BorderBits.same(copy, walled, live) : "flagged for recalculation, values as copied";
        live.propertiesDirty = false;
        live.hasTypes = 4;
        assert !BorderBits.same(copy, walled, live) : "stair bits changed";
        live.hasTypes = 0;
        live.solidFloor = false;
        assert !BorderBits.same(copy, walled, live) : "floor answer changed";
        live.solidFloor = true;
        live.getProperties().set(zombie.iso.SpriteDetails.IsoFlagType.collideN);
        assert !BorderBits.same(copy, walled, live) : "a property flag changed";

        var cl = ClassLoader.getSystemClassLoader();

        // a loaded square's flags can be older than its objects: the game reads them anew for the squares between a diagonal pair
        var stale = BorderBits.Shadows.make(j, walled);
        BorderBits.Shadows.U.putObject(stale, BorderBits.Shadows.U.objectFieldOffset(zombie.iso.IsoGridSquare.class.getDeclaredField("objects")),
            new java.util.ArrayList<zombie.iso.IsoObject>());
        BorderBits.Shadows.U.putObject(stale, BorderBits.Shadows.PROPS, wall);
        stale.zone = new zombie.iso.zones.Zone();
        stale.propertiesDirty = true;
        copy.state[walled] = 1;
        BorderBits.refresh(copy, walled, stale);
        assert copy.state[walled] == 0 : "compared again";
        BorderBits.read(copy, walled, BorderBits.Shadows.make(j, walled));
        copy.real[walled] = stale;
        assert !BorderBits.same(copy, walled, stale) : "its wall is gone from the flags as it is from the objects";
        stale.getProperties().set(zombie.iso.SpriteDetails.IsoFlagType.collideN);
        stale.propertiesDirty = true;
        BorderBits.refresh(copy, walled, stale);
        assert stale.getProperties().has(zombie.iso.SpriteDetails.IsoFlagType.collideN) : "once per join";
        BorderBits.refresh(copy, walled, null);

        byte[] chunk = BorderBits.rewrite(FastTest.bytes(BorderBits.CHUNK + ".class"), cl);
        assert chunk != null && ZombieMemoTest.verified(chunk) : "chunk";
        assert calls(chunk, "begin") == 1 && calls(chunk, "end") == 1 : "one question and one report per pair";
        assert BorderBits.rewrite(chunk, cl) == null : "already rewritten";
        byte[] square = BorderBits.rewrite(FastTest.bytes(BorderBits.SQUARE + ".class"), cl);
        assert square != null && ZombieMemoTest.verified(square) && calls(square, "recalculated") == 1;
        assert BorderBits.rewrite(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    private static long calls(byte[] cls, String name) {
        return java.lang.classfile.ClassFile.of().parse(cls).methods().stream().flatMap(m -> m.code().stream())
            .flatMap(c -> c.elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i
                && i.owner().asInternalName().equals("pzbutter/BorderBits") && i.name().equalsString(name)).count();
    }

    /** One ReCalculateAll as the rewrite runs it: true = the six calculations were skipped. */
    private static boolean pair(Object a, Object b, Object getter, boolean both) {
        boolean skip = PairMemo.begin(a, b, getter, both);
        PairMemo.end(a, b, getter, both);
        return skip;
    }

    static void runAll() throws Throwable {
        pairMemo();
        borderBits();
        gloveBoxSkipsOnlyNullContainer();
        gloveBoxOffIsStock();
        streamDefaultsWritten();
        vehicleAnimPartsRest();
        masterSwitchOffDisablesStreamKeys();
        vehicleAnimDefaultsWritten();
        pacingTests();
        hotsaveMsClamps();
        hotsaveDefaultsWritten();
        ancillaryGate();
        recalcTests();
        cameraTests();
        clockTests();
        defaultsAgreeWithFlagSet();
        wakeTests();
    }

    /** Settings.flag falls back to ON_BY_DEFAULT for a key missing from the file (premain reads it before any default is written). */
    static void defaultsAgreeWithFlagSet() {
        java.io.File f = SelfTest.tmp("agree.properties");
        f.delete();
        Settings.load(f);
        java.util.Set<String> on = new java.util.TreeSet<>();
        try {   // the written file: every visible flag line reads true exactly when the key is on by default (Plan 38 T7: only visible keys get a line)
            for (String line : java.nio.file.Files.readAllLines(f.toPath()))
                if (!line.startsWith("#") && line.endsWith("=true")) on.add(line.substring(0, line.length() - 5));
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        on.remove("enabled");   // the master switch is not a feature flag
        java.util.Set<String> set = new java.util.TreeSet<>(Settings.ON_BY_DEFAULT);
        set.removeIf(k -> !Keys.visible(Keys.BY_NAME.get(k)));
        assert on.equals(set) : "DEFAULTS =true " + on + " vs ON_BY_DEFAULT " + set;
    }

    static void clockTests() throws Throwable {
        gridPeriodRules();
        snapKeepsRealTime();
        snapLearnsThePanel();
        snapSteadyAtGrid();
        snapKeepsHitch();
        snapNoGridIsStock();
        snapBelowCapIsStock();
        snapPredictsWithoutAGrid();
        clockOffIsStock();
        clockDefaultsWritten();
    }

    static void gridPeriodRules() {
        assert FrameGrid.periodNs(true, false, 144, false, 60) == 6_944_444L;   // vsync without VRR: the refresh grid
        assert FrameGrid.periodNs(false, false, 144, false, 120) == 8_333_333L; // capped
        assert FrameGrid.periodNs(false, false, 144, true, 120) == 0L;          // uncapped, no vsync: stock
        assert FrameGrid.periodNs(true, true, 144, false, 120) == 8_333_333L;   // VRR: frames follow the cap
        assert FrameGrid.quantized(true, false, 144) && !FrameGrid.quantized(true, true, 144) && !FrameGrid.quantized(false, false, 144);
    }

    /** The learned period of the last frame, as a multiplier. */
    private static double grid() { return 60.0 * FrameGrid.period; }

    static void snapKeepsRealTime() {
        long p = 8_333_333L;
        for (double[] pat : new double[][] {{0.007, 0.00967}, {0.009, 0.010}}) {   // mean at the grid, and above it
            FrameGrid.resetForTest();
            double stockSum = 0, snapSum = 0;
            for (int i = 0; i < 1000; i++) {
                float stock = (float) (60.0 * pat[i & 1]);
                float out = FrameGrid.snap(stock, p);
                double k = out / grid();
                assert Math.abs(k - Math.rint(k)) <= 0.0101 && Math.rint(k) >= 1 : out;   // whole periods, give or take the 1 % feedback
                stockSum += stock / 60.0;
                snapSum += out / 60.0;
                assert Math.abs(snapSum - stockSum) <= 2.5 * p / 1e9 : i;                 // beyond 2 periods it is caught up at once
            }
        }
        FrameGrid.resetForTest();
    }

    /** A 59.94 Hz panel reported as 60: the period is learned, so no frame ever gains or loses a whole period. */
    static void snapLearnsThePanel() {
        FrameGrid.resetForTest();
        long nominal = 16_666_666L;
        double real = 1 / 59.94, last = 0, stockSum = 0, snapSum = 0;
        java.util.Random r = new java.util.Random(3);
        for (int i = 1; i <= 36_000; i++) {                                              // ten minutes
            double at = i * real + (r.nextDouble() - 0.5) * 0.002;
            float stock = (float) (60.0 * (at - last));
            last = at;
            float out = FrameGrid.snap(stock, nominal);
            if (i == 1) continue;                                                        // the first dt starts from 0, not from a frame
            assert Math.abs(out / 60.0 - FrameGrid.period) <= 0.0101 * FrameGrid.period : "frame " + i + ": " + out;
            stockSum += stock / 60.0;
            snapSum += out / 60.0;
        }
        assert Math.abs(FrameGrid.period - real) / real < 2e-4 : FrameGrid.period;
        assert Math.abs(snapSum - stockSum) < 0.003 : snapSum - stockSum;
        // a frame between grid points is passed through untouched
        float odd = (float) (60.0 * 2.5 * real);
        assert FrameGrid.snap(odd, nominal) == odd;
        FrameGrid.snap((float) (60.0 / 144), 6_944_444L);
        assert Math.abs(FrameGrid.period - 1 / 144.0) / (1 / 144.0) < 0.002 : "another grid starts from its own period";
        FrameGrid.resetForTest();
    }

    static void snapSteadyAtGrid() {
        FrameGrid.resetForTest();
        long p = 8_333_333L;
        float g = (float) (60.0 * p / 1e9);
        for (int i = 0; i < 100; i++) assert Math.abs(FrameGrid.snap(g, p) - g) < 1e-5f;
        FrameGrid.resetForTest();
    }

    static void snapKeepsHitch() {
        FrameGrid.resetForTest();
        long p = 8_333_333L;
        FrameGrid.snap(0.55f, p);                   // 9.2 ms on an 8.33 ms grid leaves a carry
        assert FrameGrid.carry != 0;
        assert FrameGrid.snap(5.0f, p) == 5.0f;      // stock's cap is kept
        assert FrameGrid.carry == 0;                 // and the carry is reset
        FrameGrid.resetForTest();
    }

    static void snapBelowCapIsStock() {
        FrameGrid.resetForTest();
        long p = 8_333_333L;
        float slow = (float) (60.0 * 0.0091);              // 9.1 ms frames against an 8.33 ms cap, no vsync
        float last = 0;
        for (int i = 0; i < 64; i++) last = FrameGrid.snap(slow, p, false);
        assert last == slow && FrameGrid.belowCap > 0;     // not holding the cap: stock
        FrameGrid.resetForTest();
        boolean two = false;
        for (int i = 0; i < 64; i++) two |= FrameGrid.snap(slow, p, true) > 1.5f * 60f * p / 1e9f;
        assert two && FrameGrid.belowCap == 0;             // vsync: late frames really take two refresh periods
        FrameGrid.resetForTest();
    }

    static void snapNoGridIsStock() {
        FrameGrid.resetForTest();
        assert FrameGrid.snap(0.6123f, 0) == 0.6123f;
        FrameGrid.resetForTest();
    }

    /** presentPacing=clock (Plan 33 F1 beat): with no grid to snap to, each frame steps the predicted interval, and real time is kept. */
    static void snapPredictsWithoutAGrid() {
        FrameGrid.resetForTest();
        FrameGrid.predict = true;
        java.util.Random r = new java.util.Random(1);
        double real = 0, sim = 0, worstStep = 0, last = 0;
        for (int i = 0; i < 5000; i++) {
            double dt = 0.010 + (r.nextDouble() - 0.5) * 0.004;           // 10 ms frames, +-2 ms noise
            double out = FrameGrid.snap((float) (60 * dt), 0, false) / 60.0;
            real += dt; sim += out;
            if (i > 200) worstStep = Math.max(worstStep, Math.abs(out - last));
            last = out;
        }
        assert worstStep < 0.0006 : "steps stay near the predicted interval, worst change " + worstStep;
        assert Math.abs(real - sim) < 0.030 : "simulated time follows real time: " + (real - sim);
        float hitch = (float) (60 * 0.060);
        assert FrameGrid.snap(hitch, 0, false) == hitch : "a hitch keeps its measured time";
        double after = FrameGrid.snap(0.6f, 0, false) / 60.0;
        assert Math.abs(after - 0.010) < 0.0012 : "one hitch barely moves the prediction: " + after;
        for (int i = 0; i < 400; i++) last = FrameGrid.snap((float) (60 * 0.022), 0, false) / 60.0;   // the rate halves for good
        assert Math.abs(last - 0.022) < 0.0005 : "a lasting rate change is learned: " + last;
        // a cap the game does not hold predicts too; a held cap still snaps to the grid
        FrameGrid.resetForTest();
        FrameGrid.predict = true;
        long p = 8_333_333L;
        for (int i = 0; i < 300; i++) last = FrameGrid.snap((float) (60 * (i % 2 == 0 ? 0.0105 : 0.0115)), p, false) / 60.0;
        assert Math.abs(last - 0.011) < 0.0003 : "below the cap: predicted, not stock: " + last;
        FrameGrid.resetForTest();
        assert !FrameGrid.predict;
    }

    static void clockOffIsStock() {
        ClockPatches.resetForTest();
        ClockPatches.onExit(8_000_000L);             // guard off: returns before binding or touching GameTime
        assert FrameGrid.carry == 0 && FrameGrid.ringCount == 0;
        ClockPatches.resetForTest();
    }

    static void clockDefaultsWritten() {
        java.io.File f = SelfTest.tmp("clock.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("frameClockSmooth=false") : t;
    }

    static void cameraTests() throws Throwable {
        publishStockTruncates();
        publishScreenPixelsZoomedIn();
        publishSmoothFractional();
        cameraFollowSameAtEveryRate();
        cameraSampledAtPresentTime();
        cameraPickingKeepsTheFraction();
        cameraOffIsStock();
        cameraFieldsBind();
        cameraDefaultsWritten();
        if (SelfTest.lean) return;
        driveTraceLineFormat();
        driveTraceDefaultsWritten();
    }

    static void publishStockTruncates() {
        assert CameraPixels.publish(10.7f, 1f, false, false) == 10f;
        assert CameraPixels.publish(-10.7f, 1f, false, false) == -10f;
        assert CameraPixels.publish(10.7f, 0.5f, false, false) == 10f;   // cameraScreenPixels off: stock at any zoom
    }

    static void publishScreenPixelsZoomedIn() {
        assert CameraPixels.publish(10.7f, 0.5f, false, true) == 10.5f;
        assert CameraPixels.publish(10.7f, 2f, false, true) == 10f;      // zoomed out: stock
        assert CameraPixels.publish(10.7f, 1f, false, true) == 10f;
    }

    static void publishSmoothFractional() {
        assert CameraPixels.publish(10.7f, 0.5f, true, true) == 10.7f;
        assert CameraPixels.publish(10.7f, 1f, true, false) == 10.7f;
    }

    /** The follow advances by the time between the frames' expected presents, not between the moments update() happens to run. */
    static void cameraSampledAtPresentTime() {
        CameraPatches.resetForTest();
        long frame = 16_666_667L, lead = 25_000_000L;
        assert CameraPixels.presentAt(1_000_000L, 99L) == 99L : "no present measured yet: now";
        for (int i = 0; i < 200; i++) CameraPixels.presented(lead);
        CameraPixels.presented(-5);
        CameraPixels.presented(2_000_000_000L);   // a stall is not a lead
        java.util.Random r = new java.util.Random(5);
        float first = CameraPixels.step(0, CameraPixels.presentAt(frame, frame + r.nextInt(8_000_000)), 60);
        assert first == 15f : "no earlier frame: stock";
        for (int i = 2; i < 100; i++) {
            long start = i * frame, calledAt = start + r.nextInt(8_000_000);   // update() runs at a different point of each frame
            float d = CameraPixels.step(0, CameraPixels.presentAt(start, calledAt), 60);
            assert Math.abs(d - 15f) < 1e-3 : "even steps whatever the call time: " + d;
            assert CameraPixels.step(0, CameraPixels.presentAt(start, calledAt + 1000), 60) == Float.POSITIVE_INFINITY : "a second call in one frame moves nothing";
        }
        assert CameraPixels.presentAt(0L, 77L) == 77L : "no frame start: now";
        assert CameraPixels.step(0, 5L, 60) == Float.POSITIVE_INFINITY : "time never runs backwards";
        float x = 3f; x += (9f - x) / Float.POSITIVE_INFINITY;
        assert x == 3f;
        CameraPatches.resetForTest();
    }

    static void cameraPickingKeepsTheFraction() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = CameraPixels.rewritePicking(FastTest.bytes("zombie/iso/IsoUtils.class"), l);
        assert out != null && FastTransform.verifyError(out, l) == null : "verifies";
        assert CameraPixels.rewritePicking(FastTest.bytes("zombie/GameWindow.class"), l) == null;
        int ours = 0;
        for (var m : java.lang.classfile.ClassFile.of().parse(out).methods())
            if (m.code().isPresent()) for (var e : m.code().get().elementList())
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/CameraPixels")) ours++;
        assert ours == 4 : "x and y of XToIso and YToIso: " + ours;
        CameraPatches.resetForTest();
        assert CameraPixels.picked(10.25f, 0.5f) == 10.75f : "the fraction stock's (int) drops";
    }

    static void cameraFollowSameAtEveryRate() {
        assert Math.abs(CameraPixels.followDivisor(1_000_000_000L / 60, 60) - 15f) < 1e-3 : "at the lock rate: stock";
        assert CameraPixels.followDivisor(0, 60) == 15f && CameraPixels.followDivisor(5_000_000L, 0) == 15f;
        double want = Math.pow(14.0 / 15, 60);   // what one second at a 60 lock leaves of the distance
        for (int fps : new int[] {30, 60, 144, 240}) {
            double left = 1;
            float d = CameraPixels.followDivisor(1_000_000_000L / fps, 60);
            for (int i = 0; i < fps; i++) left -= left / d;
            assert Math.abs(left - want) < 1e-4 : fps + " fps leaves " + left + ", stock at the lock rate " + want;
        }
        assert CameraPixels.followDivisor(10_000_000_000L, 60) >= 1f : "a long gap never overshoots";
        CameraPatches.resetForTest();
        assert CameraPixels.follow(0) == 15f && CameraPixels.followAgain() == 15f : "off: stock";   // 
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = CameraPixels.rewrite(FastTest.bytes(CameraPixels.CAMERA + ".class"), l);
        assert out != null && FastTransform.verifyError(out, l) == null : "verifies";
        assert CameraPixels.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null;
        CameraPatches.resetForTest();
    }



    static void cameraOffIsStock() {
        CameraPatches.resetForTest();
        zombie.iso.PlayerCamera cam = new zombie.iso.PlayerCamera(0);
        cam.rightClickX = 3.7f;
        cam.rightClickY = -2.2f;
        CameraPatches.onEnter(cam);
        CameraPatches.onExit(cam);
        assert cam.rightClickX == 3.7f && cam.rightClickY == -2.2f;   // guards off: nothing written
        assert !CameraPatches.bound;                                  // and nothing bound or read
        CameraPatches.resetForTest();
    }


    static void cameraFieldsBind() {
        assert Game.field(zombie.iso.PlayerCamera.class, "rightClickXf", float.class) != null;
        assert Game.field(zombie.iso.PlayerCamera.class, "rightClickYf", float.class) != null;
    }

    static void cameraDefaultsWritten() {
        java.io.File f = SelfTest.tmp("camera.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("driveLookSmooth=false") : t;
        assert SelfTest.dflt("cameraScreenPixels=false") : t;
    }

    static void pacingTests() throws Throwable {
        pacingFirstJoinAlwaysRuns();
        pacingDivisorCaps();
        pacingBudgetPredictsCost();
        pacingNeverHoldsLongFrames();
        pacingBacklogDrains();
        pacingIgnoresOtherQueues();
        pacingIgnoresForeignJoins();
        pacingFlagClearedOnThrow();
        pacingOffIsStock();
        pacingDefaultsWritten();
    }

    static void pacingFirstJoinAlwaysRuns() {
        assert !ChunkPacer.hold(0, 50, 19, 5_000_000_000L, 9_000_000L, 8, 1_500_000L);
    }

    static void pacingDivisorCaps() {
        assert !ChunkPacer.hold(5, 40, 19, 0, 0, 8, 0);
        assert ChunkPacer.hold(6, 40, 40, 0, 0, 8, 0);
    }

    static void pacingBudgetPredictsCost() {
        assert ChunkPacer.hold(1, 10, 19, 1_000_000L, 600_000L, 0, 1_500_000L);
        assert !ChunkPacer.hold(1, 10, 19, 1_000_000L, 400_000L, 0, 1_500_000L);
    }

    static void pacingNeverHoldsLongFrames() {
        assert !ChunkPacer.hold(1, 10, 19, 1_000_000_001L, 600_000L, 0, 1_500_000L);
    }

    static void pacingBacklogDrains() {
        assert !ChunkPacer.hold(6, 17, 13, 0, 0, 8, 0);
        assert ChunkPacer.hold(6, 16, 19, 0, 0, 8, 0);
    }

    static void pacingIgnoresForeignJoins() throws Exception {
        ChunkPacer.resetForTest();
        ChunkPacer.guard.on = true;
        ChunkPacer.inUpdate = true;
        ChunkPacer.enterThread = Thread.currentThread();
        FrameClock.frameStartNs = 1;
        long meanBefore = ChunkPacer.meanJoinNs;
        long joinsBefore = ChunkPacer.joins;
        Thread t = new Thread(() -> { ChunkPacer.joinStart(); ChunkPacer.joinEnd(); });
        t.start();
        t.join();
        assert ChunkPacer.meanJoinNs == meanBefore;
        assert ChunkPacer.joins == joinsBefore;
        ChunkPacer.resetForTest();
    }

    static void pacingIgnoresOtherQueues() throws Exception {
        ChunkPacer.resetForTest();
        zombie.util.CappedConcurrentQueue<Object> q1 = new zombie.util.CappedConcurrentQueue<>(10);
        for (int i = 0; i < 10; i++) q1.add(new Object());
        Object q2 = new Object();
        ChunkPacer.guard.on = true;
        ChunkPacer.queueRef = q1;
        ChunkPacer.inUpdate = true;
        ChunkPacer.enterThread = Thread.currentThread();
        ChunkPacer.divisor = 1;
        ChunkPacer.finishedThisFrame = 2;
        ChunkPacer.meanJoinNs = 10_000_000L;
        ChunkPacer.budgetNs = 1L;
        FrameClock.frameStartNs = System.nanoTime();
        assert ChunkPacer.onPoll(q1);
        assert !ChunkPacer.onPoll(q2);
        ChunkPacer.exit();
        assert !ChunkPacer.onPoll(q1);
        ChunkPacer.resetForTest();
    }

    static void pacingFlagClearedOnThrow() throws Exception {
        ChunkPacer.resetForTest();
        zombie.util.CappedConcurrentQueue<Object> q1 = new zombie.util.CappedConcurrentQueue<>(10);
        for (int i = 0; i < 10; i++) q1.add(new Object());
        ChunkPacer.guard.on = true;
        ChunkPacer.queueRef = q1;
        ChunkPacer.divisor = 1;
        ChunkPacer.meanJoinNs = 10_000_000L;
        ChunkPacer.budgetNs = 1L;
        FrameClock.frameStartNs = System.nanoTime();
        ChunkPacer.enter();
        ChunkPacer.finishedThisFrame = 2;
        assert ChunkPacer.onPoll(q1);
        ChunkPacer.exit();
        assert !ChunkPacer.onPoll(q1);
        me.zed_0xff.zombie_buddy.Patch.OnExit a = StreamPatches.ChunkUpdate.class.getMethod("exit").getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
        assert a != null && a.onThrowable() == Throwable.class;
        ChunkPacer.resetForTest();
    }

    static void pacingOffIsStock() {
        ChunkPacer.resetForTest();
        SelfTest.load("enabled=true\ndefaultsRev=6\nchunkHandoffDivisor=0\nchunkHandoffFrameBudgetUs=0\n");
        ChunkPacer.init();
        assert !ChunkPacer.guard.on;
        assert !ChunkPacer.onPoll(new Object());
        ChunkPacer.resetForTest();
    }

    static void pacingDefaultsWritten() {
        java.io.File f = SelfTest.tmp("pacing.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("chunkHandoffDivisor=0") : t;
        assert SelfTest.dflt("chunkHandoffFrameBudgetUs=3000") : t;
    }

    static void recalcTests() throws Throwable {
        memoSkipsSecondRecalc();
        memoMissesOnRoomChange();
        memoOutsideWindowNeverSkips();
        memoClearedOnExit();
        memoClearedOnThrow();
        memoOtherThreadNeverSkips();
        memoNestedKeepsWindow();
        memoOtherThreadCannotTakeWindow();
        memoOffIsStock();
        memoDefaultsWritten();
        memoMatchesReferenceAcrossGrowth();
        deferCheckComparesAndRestores();
        deferRunsEveryHeldUpdate();
        streamLinesHaveOwnGate();
    }

    /** The table against the plain rule (skip when this square's last room id in the window is the same), through growth and windows. */
    static void memoMatchesReferenceAcrossGrowth() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        java.util.Random rnd = new java.util.Random(7);
        Object[] squares = new Object[5000];
        for (int i = 0; i < squares.length; i++) squares[i] = new Object();
        for (int window = 0; window < 5; window++) {
            java.util.IdentityHashMap<Object, Long> want = new java.util.IdentityHashMap<>();
            int spread = window == 3 ? 40 : squares.length;                  // a small window after a large one
            RecalcMemo.enter();
            for (int i = 0; i < 20000; i++) {
                Object sq = squares[rnd.nextInt(spread)];
                long room = rnd.nextInt(8) == 0 ? 1000L + rnd.nextInt(3) : -1L;
                Long prev = want.put(sq, room);
                assert RecalcMemo.skip(sq, room) == (prev != null && prev == room) : window + " " + i;
            }
            RecalcMemo.exit();
        }
        RecalcMemo.resetForTest();
    }

    /** devRecalcDeferCheck: where a delayed link update would differ from the game's, and the game's links stay. */
    static void deferCheckComparesAndRestores() {
        final class Sq { Object[] links; Object[] later; }
        java.util.List<String> said = new java.util.ArrayList<>();
        RecalcDefer.Links was = RecalcDefer.links;
        RecalcDefer.links = new RecalcDefer.Links() {
            public Object[] read(Object sq) { return ((Sq) sq).links.clone(); }
            public void recompute(Object sq, Object getter) { ((Sq) sq).links = ((Sq) sq).later.clone(); }
            public void write(Object sq, Object[] links) { ((Sq) sq).links = links.clone(); }
            public String describe(Object sq) { said.add("sq"); return "sq"; }
        };
        try {
            RecalcDefer.reset();
            RecalcDefer.guard.on = true;
            RecalcDefer.ready = true;
            Sq same = new Sq(), differs = new Sq(), flushed = new Sq();
            Object x = new Object(), y = new Object();
            same.links = new Object[] {x, null}; same.later = new Object[] {x, null};
            differs.links = new Object[] {x, y}; differs.later = new Object[] {x, null};
            flushed.links = new Object[] {y, y}; flushed.later = new Object[] {x, y};
            RecalcDefer.pointed(same, "g");                                      // outside a window: ignored
            RecalcDefer.enter(); RecalcDefer.exit();
            assert RecalcDefer.checked == 0;
            RecalcDefer.enter();
            RecalcDefer.enter();                                                 // nested: one window
            RecalcDefer.pointed(same, "g"); RecalcDefer.pointed(same, "g"); RecalcDefer.pointed(differs, "g"); RecalcDefer.pointed(flushed, "g");
            RecalcDefer.flush(flushed);                                          // before a direct write: compared now, then forgotten
            RecalcDefer.flush(new Sq());                                         // never pointed: nothing to compare
            assert RecalcDefer.checked == 1 && RecalcDefer.differFlush == 1;
            assert flushed.links[0] == y;                                        // the game's links are put back
            RecalcDefer.exit();
            assert RecalcDefer.checked == 1;
            RecalcDefer.exit();
            assert RecalcDefer.chunks == 2 : RecalcDefer.chunks;                 // outermost windows only
            assert RecalcDefer.checked == 3 && RecalcDefer.differEnd == 1 && RecalcDefer.differFlush == 1 : RecalcDefer.checked + " " + RecalcDefer.differEnd;
            assert differs.links[1] == y && same.links[0] == x;
            assert said.size() == 2;                                             // each difference describes itself
            RecalcDefer.enter();
            RecalcDefer.pointed(differs, "g"); RecalcDefer.flushAll(); RecalcDefer.flushAll();   // another reader: compared once
            assert RecalcDefer.differRead == 1 && RecalcDefer.checkedRead == 1 && RecalcDefer.checked == 4;
            assert RecalcDefer.line().contains(", 1 of 1 before another reader or writer, ") : RecalcDefer.line();
            RecalcDefer.exit();
            assert RecalcDefer.checked == 4;
        } finally { RecalcDefer.links = was; RecalcDefer.reset(); RecalcDefer.guard.on = false; }
    }

    /** handoffLinkDefer: a held update runs once, at the first point that needs the links; a failure leaves none behind. */
    static void deferRunsEveryHeldUpdate() {
        RecalcDefer.Links was = RecalcDefer.links;
        var ran = new java.util.ArrayList<String>();
        Object a = "a", b = "b", bad = "bad";
        RecalcDefer.links = new RecalcDefer.Links() {
            public Object[] read(Object s) { throw new AssertionError("no comparing"); }
            public void recompute(Object s, Object g) {
                assert !RecalcDefer.hold(s, g);                                  // the update itself is not held
                RecalcDefer.flushAll();                                          // nor does a hook inside it start another round
                if (s == bad) throw new IllegalStateException("x");
                ran.add(s + " " + g);
            }
            public void write(Object s, Object[] l) { throw new AssertionError(); }
            public String describe(Object s) { return ""; }
        };
        try {
            RecalcDefer.reset();
            RecalcDefer.defer.on = true;
            RecalcDefer.ready = false;
            RecalcDefer.enter();
            assert !RecalcDefer.hold(a, "g");                                    // a hook is missing: nothing is held
            RecalcDefer.exit();
            RecalcDefer.ready = true;
            assert !RecalcDefer.hold(a, "g");                                    // outside a window
            RecalcDefer.enter();
            assert RecalcDefer.hold(a, "g1") && RecalcDefer.hold(a, "g2");
            boolean[] other = {true};
            Thread t = new Thread(() -> { other[0] = RecalcDefer.hold(b, "g"); RecalcDefer.flushAll(); RecalcDefer.flush(a); });
            t.start();
            try { t.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
            assert !other[0] && ran.isEmpty();                                   // window thread only
            RecalcDefer.flush(a);                                                // before a direct write: the last call's getter
            assert ran.equals(java.util.List.of("a g2")) : ran;
            assert RecalcDefer.hold(a, "g3") && RecalcDefer.hold(b, "g");
            RecalcDefer.flushAll();                                              // before a reader
            assert ran.size() == 3 && RecalcDefer.ranRead == 2 : ran;
            assert RecalcDefer.hold(b, "end");
            RecalcDefer.enter(); RecalcDefer.exit();                             // nested: still held
            assert ran.size() == 3;
            RecalcDefer.exit();
            assert ran.get(3).equals("b end") && RecalcDefer.ranEnd == 1 && RecalcDefer.ranWrite == 1 && RecalcDefer.held == 5;
            RecalcDefer.enter();
            assert RecalcDefer.hold(bad, "g") && RecalcDefer.hold(a, "last");
            RecalcDefer.exit();
            assert ran.get(4).equals("a last") : ran;                            // the failure did not drop the other
            for (int i = 0; i < 5 && RecalcDefer.defer.on; i++) { RecalcDefer.enter(); RecalcDefer.hold(bad, "g"); RecalcDefer.exit(); }
            assert !RecalcDefer.defer.on;                                        // repeated failures: off, and nothing more is held
            RecalcDefer.enter();
            assert !RecalcDefer.hold(a, "g");
            RecalcDefer.exit();
        } finally { RecalcDefer.links = was; RecalcDefer.reset(); RecalcDefer.defer.on = false; RecalcDefer.ready = null; }
    }

    static void memoSkipsSecondRecalc() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        assert RecalcMemo.skip(a, 5);
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void memoMissesOnRoomChange() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        assert !RecalcMemo.skip(a, 6);
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void memoOutsideWindowNeverSkips() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        assert !RecalcMemo.skip(a, 5);
        assert !RecalcMemo.skip(a, 5);
        RecalcMemo.resetForTest();
    }

    static void memoClearedOnExit() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        RecalcMemo.exit();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void memoClearedOnThrow() throws Exception {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        // call exit() the way the OnExit does
        RecalcMemo.exit();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        RecalcMemo.exit();
        me.zed_0xff.zombie_buddy.Patch.OnExit x = StreamPatches.LoadWindow.class.getMethod("exit", Object.class).getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
        assert x != null && x.onThrowable() == Throwable.class;
        RecalcMemo.resetForTest();
    }

    static void memoNestedKeepsWindow() {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        RecalcMemo.enter();
        RecalcMemo.exit();
        assert RecalcMemo.skip(a, 5);   // the nested exit did not end the window
        RecalcMemo.exit();
        assert !RecalcMemo.skip(a, 5);  // the outer exit did
        RecalcMemo.resetForTest();
    }

    static void memoOtherThreadCannotTakeWindow() throws Exception {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        Thread t = new Thread(() -> { RecalcMemo.enter(); RecalcMemo.exit(); });
        t.start();
        t.join();
        assert RecalcMemo.skip(a, 5);   // still this thread's window, memo intact
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void memoOtherThreadNeverSkips() throws Exception {
        RecalcMemo.resetForTest();
        RecalcMemo.guard.on = true;
        Object a = new Object();
        RecalcMemo.enter();
        assert !RecalcMemo.skip(a, 5);
        boolean[] got = new boolean[2];
        Thread t = new Thread(() -> {
            got[0] = RecalcMemo.skip(a, 5);
            got[1] = RecalcMemo.skip(a, 5);
        });
        t.start();
        t.join();
        assert !got[0] && !got[1];
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void memoOffIsStock() {
        RecalcMemo.resetForTest();
        Object a = new Object();
        RecalcMemo.enter();
        // guard off
        RecalcMemo.guard.on = false;
        assert !RecalcMemo.skip(a, 5);
        assert !RecalcMemo.skip(a, 5);
        // nothing recorded: done cleared anyway on exit; check count zero
        assert RecalcMemo.recalcRun == 0 && RecalcMemo.recalcSkipped == 0;
        RecalcMemo.exit();
        RecalcMemo.resetForTest();
    }

    static void streamLinesHaveOwnGate() {
        RecalcMemo.resetForTest();
        boolean et = EntityTiming.guard.on, zs = ZombieStats.guard.on;
        Thread mt = FrameClock.mainThread;
        EntityTiming.guard.on = false;
        ZombieStats.guard.on = false;
        FrameClock.mainThread = Thread.currentThread();
        StreamPatches.streamStarted = false;
        RecalcMemo.guard.on = true;   // only a streaming key on
        FrameEnd.run();
        assert StreamPatches.streamStarted;   // reached StreamPatches.tick without entityTiming or zombieStats
        RecalcMemo.resetForTest();
        // every key whose minute line tick() prints must reach it on its own: the five older gate keys off (earlier tests leave some on)
        Guard[] older = {ChunkPacer.guard, RecalcMemo.guard, RecalcDefer.guard, RecalcDefer.defer, StreamWake.guard};
        boolean[] olderWas = new boolean[older.length];
        for (int i = 0; i < older.length; i++) { olderWas[i] = older[i].on; older[i].on = false; }
        boolean timingWas = StreamWake.timing;
        StreamWake.timing = false;
        for (Guard g : new Guard[] {StreamPatches.hotsaveGuard, HotSaveStages.guard, HotSaveSlack.guard, LightRead.guard}) {
            boolean was = g.on;
            StreamPatches.streamStarted = false;
            g.on = true;
            FrameEnd.run();
            g.on = was;
            assert StreamPatches.streamStarted : g.name + " alone does not reach the minute lines";
        }
        for (int i = 0; i < older.length; i++) older[i].on = olderWas[i];
        StreamWake.timing = timingWas;
        StreamPatches.streamStarted = false;
        EntityTiming.guard.on = et;
        ZombieStats.guard.on = zs;
        FrameClock.mainThread = mt;
    }

    static void memoDefaultsWritten() {
        java.io.File f = SelfTest.tmp("recalc.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("handoffRecalcFast=true") : t;
    }

    static void gloveBoxSkipsOnlyNullContainer() {
        assert VehicleFixes.skipGloveBox(true, true);
        assert !VehicleFixes.skipGloveBox(true, false);
        assert !VehicleFixes.skipGloveBox(false, true);
        assert !VehicleFixes.skipGloveBox(false, false);
    }

    static void gloveBoxOffIsStock() {
        VehicleFixes.resetForTest();
        assert !VehiclePatches.onGloveBox(new Object());
        assert VehicleFixes.gloveSkipped == 0;
        VehicleFixes.resetForTest();
    }

    static void streamDefaultsWritten() {
        java.io.File f = SelfTest.tmp("stream.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("gloveBoxFix=false") : t;
        assert SelfTest.dflt("handoffRecalcFast=true") : t;
        assert SelfTest.dflt("driveLookSmooth=false") : t;
        assert SelfTest.dflt("cameraScreenPixels=false") : t;
    }

    static void hotsaveMsClamps() {
        assert StreamPatches.hotsaveMs(0) == 1_000L;
        assert StreamPatches.hotsaveMs(30) == 30_000L;
        assert StreamPatches.hotsaveMs(9999) == 600_000L;
        SelfTest.load("enabled=true\ndefaultsRev=6\nhotsaveIntervalSec=0\n");
        StreamPatches.hotsaveGuard.on = false;
        StreamPatches.init();
        assert !StreamPatches.hotsaveGuard.on;
        SelfTest.load("enabled=true\n");
        StreamPatches.init();
        assert !StreamPatches.hotsaveGuard.on : "off by default";
        SelfTest.load("enabled=true\ndefaultsRev=13\nhotsaveIntervalSec=45\n");
        StreamPatches.init();
        assert StreamPatches.hotsaveGuard.on;
        StreamPatches.hotsaveGuard.on = false;
    }

    static void ancillaryGate() {
        long s = 1_000_000_000L, t0 = -5 * s;   // nanoTime may be negative
        StreamPatches.resetAncillaryForTest(30);
        StreamPatches.hotsaveGuard.on = false;
        assert !StreamPatches.skipAncillary(t0) : "guard off: stock";
        StreamPatches.hotsaveGuard.on = true;
        assert !StreamPatches.skipAncillary(t0) : "first drain saves";
        assert StreamPatches.skipAncillary(t0 + s) : "inside the interval";
        assert StreamPatches.skipAncillary(t0 + 30 * s - 1) : "one ns early";
        assert !StreamPatches.skipAncillary(t0 + 30 * s) : "interval over";
        assert StreamPatches.skipAncillary(t0 + 31 * s) : "the interval restarts at each save, not at each skip";
        assert StreamPatches.ancillaryRan == 2 && StreamPatches.ancillarySkipped == 3 : "counts for the applied check";
        StreamPatches.hotsaveGuard.on = false;
    }

    static void hotsaveDefaultsWritten() {
        java.io.File f = SelfTest.tmp("hotsave.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("hotsaveIntervalSec=0") : t;
        assert SelfTest.dflt("hotsaveFlagIntervalSec=0") : t;
    }

    /** A parked car's door: with the default settings its bones rest once nothing has changed for a while, and move again at the first change. */
    static void vehicleAnimPartsRest() throws Exception {
        long was = FrameClock.frameNo;
        SelfTest.load("enabled=true\ndefaultsRev=2\n");
        VehicleFixes.animGuard.arm();
        assert VehicleFixes.animGuard.on : "on by default";
        try {
            var k = zombie.core.skinnedmodel.animation.AnimationPlayer.class.getDeclaredConstructor();
            k.setAccessible(true);
            var player = k.newInstance();
            Game.poke(player.getClass(), "skinningData", player, ModScanTest.unsafe().allocateInstance(zombie.core.skinnedmodel.model.SkinningData.class));
            var track = zombie.core.skinnedmodel.animation.AnimationTrack.alloc();
            player.getMultiTrack().addTrack(track);
            var car = ModScanTest.unsafe().allocateInstance(zombie.vehicles.BaseVehicle.class);

            track.isPlaying = false;   // how BaseVehicle.playPartAnim leaves a door that stands open or closed
            rests(car, player, 25);
            assert rests(car, player, 300) == 290 : "a standing part runs once in 30 frames";
            track.setBlendWeight(0.5f);
            FrameClock.frameNo++;
            assert !VehiclePatches.onAnimPart(car, player, null) : "a change runs at once";
            track.isPlaying = true;   // the door swings
            assert rests(car, player, 100) == 0 : "a moving part runs in every frame";
            track.isPlaying = false;
            rests(car, player, 25);
            VehicleFixes.animGuard.on = false;
            assert rests(car, player, 60) == 0 : "off: the game's way";
        } finally { VehicleFixes.resetForTest(); FrameClock.frameNo = was; }
    }

    private static int rests(Object car, Object player, int frames) {
        int n = 0;
        for (int i = 0; i < frames; i++) { FrameClock.frameNo++; if (VehiclePatches.onAnimPart(car, player, null)) n++; }
        return n;
    }

    static void vehicleAnimDefaultsWritten() {
        java.io.File f = SelfTest.tmp("veh.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("vehicleAnimIdleSkip=true") : t;
    }

    static void masterSwitchOffDisablesStreamKeys() throws Exception {
        java.io.File f = SelfTest.tmp("masterstream.properties");
        f.delete();
        java.nio.file.Files.writeString(f.toPath(),
            "enabled=false\nchunkHandoffDivisor=5\nchunkHandoffFrameBudgetUs=100\nhotsaveIntervalSec=30\n");
        Settings.load(f);
        ChunkPacer.resetForTest();
        VehicleFixes.resetForTest();
        StreamPatches.init();
        assert !ChunkPacer.guard.on;
        assert !StreamPatches.hotsaveGuard.on;
        ChunkPacer.resetForTest();
        VehicleFixes.resetForTest();
    }

    static void wakeTests() throws Exception {
        wakeParkBounded();
        wakeReturnsOnJob();
        wakeJobBeforeSleep();
        wakeOffIsThreadSleep();
        wakeEndsBothIdleSleeps();
        wakeRewritesOnlySleeps();
        wakeTransformIgnoresOtherClasses();
        streamTimingKeepsOldestAdd();
        wakeDefaultsWritten();
    }

    static void wakeParkBounded() {
        StreamWake.resetForTest();
        StreamWake.guard.on = true;
        long t0 = System.nanoTime();
        try { StreamWake.sleep(30); } catch (InterruptedException e) { throw new RuntimeException(e); }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assert ms >= 25 && ms <= 60 : ms;
        StreamWake.resetForTest();
    }

    static void wakeReturnsOnJob() {
        StreamWake.resetForTest();
        StreamWake.guard.on = true;
        final long[] ret = {-1};
        Thread th = new Thread(() -> {
            long t0 = System.nanoTime();
            try { StreamWake.sleep(140); } catch (InterruptedException e) { return; }
            ret[0] = (System.nanoTime() - t0) / 1_000_000L;
        });
        th.start();
        try { Thread.sleep(5); } catch (InterruptedException e) {}
        StreamWake.jobAdded();
        try { th.join(200); } catch (InterruptedException e) {}
        assert !th.isAlive() && ret[0] >= 0 && ret[0] <= 30 : ret[0];   // finished, and early
        StreamWake.resetForTest();
    }

    static void wakeJobBeforeSleep() {
        StreamWake.resetForTest();
        StreamWake.guard.on = true;
        StreamWake.jobAdded();
        long t0 = System.nanoTime();
        try { StreamWake.sleep(140); } catch (InterruptedException e) { throw new RuntimeException(e); }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assert ms <= 5 : ms;
        StreamWake.resetForTest();
    }

    static void wakeOffIsThreadSleep() {
        StreamWake.resetForTest();
        StreamWake.guard.on = false;
        long t0 = System.nanoTime();
        try { StreamWake.sleep(20); } catch (InterruptedException e) { throw new RuntimeException(e); }
        long ms1 = (System.nanoTime() - t0) / 1_000_000L;
        assert ms1 >= 20 : ms1;
        StreamWake.jobAdded();             // off: sets nothing
        StreamWake.guard.on = true;
        t0 = System.nanoTime();
        try { StreamWake.sleep(30); } catch (InterruptedException e) { throw new RuntimeException(e); }
        long ms2 = (System.nanoTime() - t0) / 1_000_000L;
        assert ms2 >= 25 : ms2;
        StreamWake.resetForTest();
    }

    static void wakeEndsBothIdleSleeps() throws Exception {
        StreamWake.resetForTest();
        StreamWake.guard.on = true;
        StreamWake.loopStart();
        StreamWake.jobAdded();             // queued during the first idle sleep (threadLoop 450) ...
        long t0 = System.nanoTime();
        StreamWake.sleep(140);
        StreamWake.sleep(140);             // ... must also end the second one (492): the queue is polled only at the loop top
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assert ms <= 5 : ms;
        assert StreamWake.woken == 2 && StreamWake.sleeps == 2;
        StreamWake.loopStart();            // the next pass polled the queue: sleeping again parks
        t0 = System.nanoTime();
        StreamWake.sleep(30);
        ms = (System.nanoTime() - t0) / 1_000_000L;
        assert ms >= 25 : ms;
        t0 = System.nanoTime();
        StreamWake.sleep(0);               // 0 ms stays Thread.sleep(0)
        assert StreamWake.sleeps == 3;
        StreamWake.resetForTest();
    }

    static void wakeRewritesOnlySleeps() {
        try {
            java.io.InputStream in = ClassLoader.getSystemResourceAsStream("zombie/iso/WorldStreamer.class");
            byte[] orig = in.readAllBytes(); in.close();
            byte[] tr = FastTransform.wake(orig, ClassLoader.getSystemClassLoader());
            assert tr != null;
            var cf = java.lang.classfile.ClassFile.of();
            var a = cf.parse(orig); var b = cf.parse(tr);
            assert a.methods().size() == b.methods().size();
            for (int k = 0; k < a.methods().size(); k++) {
                var ma = a.methods().get(k); var mb = b.methods().get(k);
                String name = ma.methodName().stringValue() + ma.methodType().stringValue();
                assert name.equals(mb.methodName().stringValue() + mb.methodType().stringValue()) : name;
                java.util.List<String> ia = invokes(ma), ib = invokes(mb);
                if (name.equals("threadLoop()V")) {
                    assert java.util.Collections.frequency(ib, "pzbutter/StreamWake.loopStart()V") == 1 : ib;
                    assert ib.get(0).equals("pzbutter/StreamWake.loopStart()V") : ib;   // first call: before the jobQueue poll
                    ib.remove(0);
                    assert java.util.Collections.frequency(ia, "java/lang/Thread.sleep(J)V") == 4 : ia;
                    assert !ib.contains("java/lang/Thread.sleep(J)V") : ib;
                    assert java.util.Collections.frequency(ib, "pzbutter/StreamWake.sleep(J)V") == 4 : ib;
                    ia.removeIf(x -> x.equals("java/lang/Thread.sleep(J)V"));
                    ib.removeIf(x -> x.equals("pzbutter/StreamWake.sleep(J)V"));
                    assert ia.equals(ib) : name;
                } else {
                    assert codeText(ma).equals(codeText(mb)) : name;   // every other method unchanged
                }
            }
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static java.util.List<String> invokes(java.lang.classfile.MethodModel m) {
        java.util.List<String> r = new java.util.ArrayList<>();
        m.code().ifPresent(c -> { for (var e : c) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i)
            r.add(i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue()); });
        return r;
    }

    static String codeText(java.lang.classfile.MethodModel m) {
        StringBuilder sb = new StringBuilder();
        m.code().ifPresent(c -> { for (var e : c) if (e instanceof java.lang.classfile.Instruction i) sb.append(i).append('\n'); });
        return sb.toString();
    }

    static void streamTimingKeepsOldestAdd() throws Exception {
        StreamWake.resetForTest();
        StreamWake.timing = true;
        StreamWake.jobAdded();
        Thread.sleep(20);
        StreamWake.jobAdded();   // a later add must not move the stamp
        StreamWake.pickup();
        assert StreamWake.latencyCount == 1 && StreamWake.latencyMaxNs >= 19_000_000L : StreamWake.latencyMaxNs;
        StreamWake.pickup();     // nothing waiting: no sample
        assert StreamWake.latencyCount == 1;
        StreamWake.resetForTest();
        StreamWake.jobAdded();   // timing off: nothing stamped
        StreamWake.pickup();
        assert StreamWake.latencyCount == 0;
        StreamWake.resetForTest();
    }

    static void wakeTransformIgnoresOtherClasses() {
        try {
            java.io.InputStream in = ClassLoader.getSystemResourceAsStream("java/lang/Object.class");
            byte[] orig = in.readAllBytes(); in.close();
            assert FastTransform.wake(orig, ClassLoader.getSystemClassLoader()) == null;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static void wakeDefaultsWritten() {
        java.io.File f = SelfTest.tmp("wake.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("wake=true") : t;
        assert SelfTest.lean || SelfTest.dflt("streamTiming=false") : t;
    }

    static void driveTraceLineFormat() {
        assert "1,0,2,3.000,4.000,5.000,6.000,7.000,8.000,9.000,10,x".equals(
            DriveTrace.line(1, 0, 2, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10, "x"));
    }

    static void driveTraceDefaultsWritten() {
        java.io.File f = SelfTest.tmp("drivetrace.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("driveTrace=false") : t;
    }
}

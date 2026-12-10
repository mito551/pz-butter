package pzbutter;

/** Plan 32 windGate: the observation and hysteresis core, the call-site gate, and the rewrite anchors. */
final class WindGateTest {
    private WindGateTest() {}

    static void run() throws Exception {
        windGateDefaultsOff();
        atRestNeedsAllEightZero();
        calmAfter180AgreeingFrames();
        windyAtOnce();
        nonRestQueryFlipsAtOnce();
        flipCallsInvalidateOnce();
        foreignEffectPassesThrough();
        disarmAfter400StaleFlips();
        resetsOnWorldExit();
        tripInvalidatesCalmPools();
        tickNeedsBothRewrites();
        rewriteAnchorsExact();
        devWindAndTeleportParse();
    }

    /** Two fake pools: pool 0 holds a, pool 1 holds b; an effect is a double[1] whose [0] is its offset. */
    private static double[] a, b;
    private static int invalidations;

    private static void setup() {
        WindGate.reset();
        WindGate.guard.on = true;
        a = new double[1]; b = new double[1];
        WindGate.registerPools(java.util.List.of(a), java.util.List.of(b));
        WindGate.rest = o -> ((double[]) o)[0] == 0;
        invalidations = 0;
        WindGate.invalidate = () -> invalidations++;
    }

    private static void teardown() {
        WindGate.guard.on = false;
        WindGate.reset();
        WindGate.rest = WindGate::effectAtRest;
        WindGate.invalidate = WindGate::invalidateLoadedChunks;
    }

    static void windGateDefaultsOff() throws Exception {
        Settings.load(SelfTest.write("enabled=true\n"));
        WindGate.init();
        assert !WindGate.guard.on : "windGate is off by default";
        assert Keys.BY_NAME.get("windGate").dflt().equals("false");
    }

    static void atRestNeedsAllEightZero() {
        assert WindGate.atRest(0, 0, 0, 0, 0, 0, 0, 0);
        assert WindGate.atRest(-0.0, 0, 0, 0, 0, 0, 0, -0.0) : "-0.0 counts as rest";
        for (int i = 0; i < 8; i++) {
            double[] v = new double[8];
            v[i] = 1e-9;
            assert !WindGate.atRest(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7]) : "offset " + i + " non-zero is not at rest";
        }
    }

    static void calmAfter180AgreeingFrames() {
        setup();
        for (int i = 1; i < WindGate.FRAMES; i++) { WindGate.observe(); assert !WindGate.isCalm(0) : "frame " + i; }
        WindGate.observe();
        assert WindGate.isCalm(0) && WindGate.isCalm(1) : "the 180th frame at rest turns both pools calm";
        assert invalidations == 1 : "both pools flipped in one tick: one invalidation";
        teardown();
        setup();
        for (int i = 0; i < 100; i++) WindGate.observe();
        b[0] = 0.1;
        WindGate.observe();
        for (int i = 0; i < 100; i++) { b[0] = 0; WindGate.observe(); }
        assert !WindGate.isCalm(1) && WindGate.isCalm(0) : "a not-at-rest frame restarts pool 1 only";
        teardown();
    }

    static void windyAtOnce() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        assert WindGate.isCalm(0) && WindGate.isCalm(1);
        int before = invalidations;
        a[0] = 0.25;
        WindGate.observe();
        assert !WindGate.isCalm(0) && WindGate.isCalm(1) : "pool 0 windy on the first swaying tick, pool 1 stays calm";
        assert invalidations == before + 1;
        teardown();
    }

    static void nonRestQueryFlipsAtOnce() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        assert WindGate.gate(a) == null : "a calm pool's entry at rest answers null";
        int before = invalidations;
        a[0] = 3;
        assert WindGate.gate(a) == a : "a swaying entry is returned unchanged";
        assert !WindGate.isCalm(0) && invalidations == before + 1 && WindGate.staleCount() == 1;
        teardown();
    }

    static void flipCallsInvalidateOnce() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        assert invalidations == 1;
        for (int i = 0; i < 50; i++) WindGate.observe();
        assert invalidations == 1 : "no invalidation while the state holds";
        teardown();
    }

    static void foreignEffectPassesThrough() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        double[] other = new double[1];
        assert WindGate.gate(other) == other : "a dynamic effect that is not a pool member is unchanged";
        assert WindGate.gate(null) == null;
        teardown();
    }

    static void disarmAfter400StaleFlips() {
        setup();
        for (int n = 0; n < WindGate.STALE_LIMIT; n++) {
            WindGate.forceCalm(0);
            a[0] = 1;
            WindGate.gate(a);
        }
        assert !WindGate.guard.on : "400 stale flips disarm the gate";
        teardown();
    }

    static void resetsOnWorldExit() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        WindGate.reset();
        assert !WindGate.isCalm(0) && !WindGate.isCalm(1) && WindGate.flipCount() == 0 && !WindGate.poolsRegistered();
        teardown();
    }

    static void tripInvalidatesCalmPools() {
        setup();
        for (int i = 0; i < WindGate.FRAMES; i++) WindGate.observe();
        int before = invalidations;
        for (int i = 0; i < 5; i++) WindGate.guard.fail(new IllegalStateException("x"));
        assert !WindGate.guard.on : "five failures switch the gate off";
        assert invalidations == before + 1 : "chunks baked while a pool was calm are invalidated once when the gate trips";
        teardown();
    }

    static void tickNeedsBothRewrites() {
        int saved = WindGate.applied;
        try {
            setup();
            WindGate.applied = 1;
            for (int i = 0; i < WindGate.FRAMES; i++) WindGate.tick();
            assert !WindGate.isCalm(0) : "one rewrite applied: the gate does nothing";
            WindGate.applied = WindGate.BOTH;
            for (int i = 0; i < WindGate.FRAMES; i++) WindGate.tick();
            assert WindGate.isCalm(0) : "both applied: the gate observes";
            teardown();
        } finally { WindGate.applied = saved; }
    }

    static void rewriteAnchorsExact() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] cell = BakeRewrites.windCell(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert cell != null && ZombieMemoTest.verified(cell) : "FBORenderCell: both predicates rewritten";
        byte[] hl = BakeRewrites.windHighlight(FastTest.bytes(BakeRewrites.HIGHLIGHT + ".class"), cl);
        assert hl != null && ZombieMemoTest.verified(hl) : "FBORenderObjectHighlight rewritten";
        assert BakeRewrites.windCell(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert BakeRewrites.windHighlight(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        // one anchor too many or too few is a refusal
        byte[] src = FastTest.bytes(BakeRewrites.CELL + ".class");
        assert BakeRewrites.windCall(src, cl, BakeRewrites.CELL, "isObjectRenderLayer_MinusFloor", "(Lzombie/iso/IsoObject;)Z", 2, 1) == null : "wrong wind count";
        assert BakeRewrites.windCall(src, cl, BakeRewrites.CELL, "isObjectRenderLayer_MinusFloor", "(Lzombie/iso/IsoObject;)Z", 1, 0) == null : "wrong apply count";
        // chained after another key's rewrite of the same class
        byte[] both = BakeRewrites.windCell(BakeRewrites.treeLazy(src, cl), cl);
        assert both != null && ZombieMemoTest.verified(both) : "after treeRebakeLazy's rewrite";
    }

    static void devWindAndTeleportParse() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        assert SceneDriver.applyWounds("off", w).isEmpty() && SceneDriver.applyWounds("4", w).equals("wounds 4");
        assert SceneDriver.applyWounds("0", w).endsWith("ignored") && SceneDriver.applyWounds("16", w).endsWith("ignored") && SceneDriver.applyWounds("x", w).endsWith("ignored");
        assert SceneDriver.applyWind("off", w).isEmpty() && w.lastWind == -9f;
        assert SceneDriver.applyWind("calm", w).equals("wind 0.0") && w.lastWind == 0f;
        SceneDriver.applyWind("windy", w);
        assert w.lastWind == 0.5f;
        SceneDriver.applyWind("0.25", w);
        assert w.lastWind == 0.25f;
        w.lastWind = -9f;
        assert SceneDriver.applyWind("2", w).endsWith("ignored") && SceneDriver.applyWind("gale", w).endsWith("ignored") && w.lastWind == -9f;
        assert SceneDriver.applyTeleport("off", w).isEmpty() && w.lastTeleport == null;
        assert SceneDriver.applyTeleport("10600,9400,0", w).equals("teleport 10600,9400,0") && w.lastTeleport[0] == 10600 && w.lastTeleport[1] == 9400 && w.lastTeleport[2] == 0;
        SceneDriver.applyTeleport("5,6", w);
        assert w.lastTeleport[2] == 0;
        w.lastTeleport = null;
        assert SceneDriver.applyTeleport("5,x,0", w).endsWith("ignored") && SceneDriver.applyTeleport("1,2,3,4", w).endsWith("ignored") && SceneDriver.applyTeleport("1,2,9", w).endsWith("ignored") && w.lastTeleport == null;
    }
}

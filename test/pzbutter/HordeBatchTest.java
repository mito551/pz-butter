package pzbutter;

/** Phase I: horde GPU batching on the game's own instanced pipeline. */
final class HordeBatchTest {
    private HordeBatchTest() {}

    static void run() {
        platformGate();
        instancedSwapStaysOff();
        passDirectWhenClosed();
        queueOnlyInsideTheWindow();
        hordeRewrites();
        atlasAdjacency();
        atlasTailOwed();
        atlasFlushSkip();
        atlasRewrites();
        prewarmOnce();
        prewarmThrowLatched();
    }

    static void prewarmOnce() {
        assert RenderPrewarm.ready(true, false, true, true);
        assert !RenderPrewarm.ready(false, false, true, true) && !RenderPrewarm.ready(true, true, true, true) && !RenderPrewarm.ready(true, false, false, true) && !RenderPrewarm.ready(true, false, true, false);
        RenderPrewarm.reset();
        int[] n = {0};
        assert RenderPrewarm.run(java.util.List.of(() -> n[0]++, () -> n[0]++)) == 2 && n[0] == 2;
        assert RenderPrewarm.doneForTest() : "latched";
        RenderPrewarm.reset();
    }

    static void prewarmThrowLatched() {
        RenderPrewarm.reset();
        int[] n = {0};
        int ok = RenderPrewarm.run(java.util.List.of(() -> { throw new IllegalStateException("gl"); }, () -> n[0]++));
        assert ok == 1 && n[0] == 1 : "a step that throws does not stop the later ones";
        assert RenderPrewarm.doneForTest() : "no retry";
        RenderPrewarm.reset();
    }

    static void atlasAdjacency() {
        Object a = new Object(), b = new String("x");
        assert AtlasBatch.adjacent(a, new Object()) : "same class: adjacent quads";
        assert !AtlasBatch.adjacent(a, b) && !AtlasBatch.adjacent(null, a) && !AtlasBatch.adjacent(a, null) : "another command between: no sharing";
    }

    static void atlasTailOwed() {
        AtlasBatch.reset();
        Object q1 = new Object(), q2 = new Object();
        assert !AtlasBatch.begin(q1) : "first quad owes nothing";
        assert !AtlasBatch.skip(q1) : "not marked: the stock tail runs";
        AtlasBatch.SKIP_FOR_TEST.add(q2);
        AtlasBatch.begin(q2);   // an early return of q2: the mark is gone with it
        assert !AtlasBatch.begin(new Object()) : "early return owes no tail";
        assert !AtlasBatch.SKIP_FOR_TEST.contains(q2) : "no stale mark on a drawer that returned early";
        AtlasBatch.reset();
        AtlasBatch.SKIP_FOR_TEST.add(q1);
        assert !AtlasBatch.begin(q1) && AtlasBatch.skip(q1) : "marked: tail skipped";
        assert AtlasBatch.begin(q2) : "the next quad owes it";
        assert !AtlasBatch.begin(q2) : "paid once";
        assert !AtlasBatch.skip(q2);
        AtlasBatch.reset();
    }

    /** B7: the flush is skipped only for a quad marked as followed by a same-atlas quad; the mark goes with the quad. */
    static void atlasFlushSkip() {
        AtlasBatch.reset();
        var was = AtlasBatch.atlasOf;
        try {
            Object atlasA = new Object(), atlasB = new Object();
            AtlasBatch.atlasOf = d -> d instanceof Object[] o ? o[0] : null;
            Object[] q1 = { atlasA }, q2 = { atlasA }, q3 = { atlasB }, q4 = { null }, q5 = { null };
            assert AtlasBatch.sameAtlas(q1, q2) && !AtlasBatch.sameAtlas(q1, q3) && !AtlasBatch.sameAtlas(q4, q5) : "same atlas object only; an unreadable one never matches";
            AtlasBatch.begin(q1);
            assert !AtlasBatch.skipFlush(q1) : "not marked: the stock flush";
            AtlasBatch.FLUSH_SKIP_FOR_TEST.add(q2);
            AtlasBatch.begin(q2);
            assert AtlasBatch.skipFlush(q2) : "marked: the flush is skipped";
            assert !AtlasBatch.skipFlush(q2) : "once";
            AtlasBatch.FLUSH_SKIP_FOR_TEST.add(q3);
            AtlasBatch.begin(q2);   // another quad begins without q3 having run
            assert AtlasBatch.FLUSH_SKIP_FOR_TEST.contains(q3) : "only the drawer that begins loses its mark";
            AtlasBatch.begin(q3);
            assert !AtlasBatch.FLUSH_SKIP_FOR_TEST.contains(q3) : "taken at begin, so an early return leaves no stale mark";
        } finally { AtlasBatch.atlasOf = was; AtlasBatch.reset(); }
    }

    static void atlasRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.atlasQueue(FastTest.bytes("zombie/core/SpriteRenderer.class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BakeRewrites.atlasRender(FastTest.bytes(BakeRewrites.ATLAS_DRAWER + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.atlasQueue(z, cl) == null && BakeRewrites.atlasRender(z, cl) == null;
    }

    /** C-376: the game's debug instanced shader drew characters' blood black (launch 6); the swap stays off even with its unit on. */
    static void instancedSwapStaysOff() {
        Settings.legacyLines = false;   // a player's file: parts answer like their unit
        try {
            Settings.load(SelfTest.write("enabled=true\ncharacters=true\n"));
            assert Settings.flag("characters") : "the characters unit is on";
            HordeBatch.init();
            assert !HordeBatch.on : "hordeBatch (the instanced swap) is forced off";
        } finally { Settings.legacyLines = true; }
    }

    static void platformGate() {
        assert HordeBatch.eligiblePlatform("Linux") && HordeBatch.eligiblePlatform("Windows 11");
        assert !HordeBatch.eligiblePlatform("Mac OS X");
    }

    static void passDirectWhenClosed() {
        assert !HordeBatch.swapOn() : "off by default: the game's debug gate answers false";
    }

    /** The game flushes its queue once per frame, at the end of the moving-object pass: a draw is queued only inside the window that pass opens, and a window left open dies with its render state. */
    static void queueOnlyInsideTheWindow() {
        boolean was = HordeBatch.on;
        try {
            HordeBatch.on = true;
            HordeBatch.flushed();
            assert !HordeBatch.windowOpen;
            HordeBatch.OPEN.render();
            assert HordeBatch.windowOpen && !HordeBatch.immediate(new Object(), new Object()) : "inside the window the draw is queued as the game does";
            HordeBatch.flushed();
            assert !HordeBatch.windowOpen : "the flush closes the window";
            HordeBatch.OPEN.render();
            HordeBatch.stateEnded();
            assert !HordeBatch.windowOpen : "a window left open ends with its render state";
            HordeBatch.on = false;
            HordeBatch.OPEN.render();
            assert !HordeBatch.immediate(new Object(), new Object()) : "off: the game's own queue";
        } finally { HordeBatch.on = was; HordeBatch.flushed(); }
    }

    static void hordeRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.hordeSwap(FastTest.bytes("zombie/core/skinnedmodel/model/Model.class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.hordeSwap(z, cl) == null;
        byte[] w = BakeRewrites.hordeWindow(FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderCell.class"), cl);
        assert w != null && ZombieMemoTest.verified(w) : "renderMovingObjects opens the window first";
        assert BakeRewrites.hordeWindow(z, cl) == null;
    }
}

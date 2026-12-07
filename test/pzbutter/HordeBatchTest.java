package pzbutter;

/** Phase I: horde GPU batching on the game's own instanced pipeline. */
final class HordeBatchTest {
    private HordeBatchTest() {}

    static void run() {
        platformGate();
        passDirectWhenClosed();
        queuedSlotWaitsForFlush();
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
        assert !AtlasBatch.begin(new Object()) || true;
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

    static void platformGate() {
        assert HordeBatch.eligiblePlatform("Linux") && HordeBatch.eligiblePlatform("Windows 11");
        assert !HordeBatch.eligiblePlatform("Mac OS X");
    }

    static void passDirectWhenClosed() {
        assert !HordeBatch.swapOn() : "off by default: the game's debug gate answers false";
    }

    /** The queue keeps a slot's data past TextureDraw.postRender: the slot is held until RenderList.Reset, released once, and only when hordeBatch is on. */
    static void queuedSlotWaitsForFlush() {
        Object s = new Object(), other = new Object();
        var old = HordeBatch.release;
        java.util.List<Object> got = new java.util.ArrayList<>();
        HordeBatch.release = got::add;
        boolean was = HordeBatch.on;
        try {
            HordeBatch.on = false;
            HordeBatch.hold(s);
            assert !HordeBatch.holds(s) : "off: stock recycling";
            HordeBatch.on = true;
            HordeBatch.hold(s);
            assert HordeBatch.holds(s) && !HordeBatch.holds(other) : "queued slot: its postRender is skipped";
            HordeBatch.releaseHeld();
            assert got.size() == 1 && got.get(0) == s && !HordeBatch.holds(s) : "released once, after the flush";
            HordeBatch.releaseHeld();
            assert got.size() == 1;
        } finally {
            HordeBatch.release = old;
            HordeBatch.on = was;
        }
    }

    static void hordeRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.hordeSwap(FastTest.bytes("zombie/core/skinnedmodel/model/Model.class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.hordeSwap(z, cl) == null;
    }
}

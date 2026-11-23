package pzbutter;

/** Phase I: horde GPU batching on the game's own instanced pipeline. */
final class HordeBatchTest {
    private HordeBatchTest() {}

    static void run() {
        platformGate();
        passDirectWhenClosed();
        hordeRewrites();
        atlasAdjacency();
        atlasTailOwed();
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

    static void hordeRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.hordeSwap(FastTest.bytes("zombie/core/skinnedmodel/model/Model.class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.hordeSwap(z, cl) == null;
    }
}

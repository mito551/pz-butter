package pzbutter;

/** Phase I: horde GPU batching on the game's own instanced pipeline. */
final class HordeBatchTest {
    private HordeBatchTest() {}

    static void run() {
        queueOnlyZombiesInWindow();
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
        AtlasBatch.SKIP_FOR_TEST.add(q1);
        assert AtlasBatch.skip(q1) : "marked: tail skipped";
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

    static void queueOnlyZombiesInWindow() {
        Class<?> z = zombie.characters.IsoZombie.class;
        assert HordeBatch.queueable(true, true, z, z);
        assert !HordeBatch.queueable(false, true, z, z) : "outside the moving-object pass";
        assert !HordeBatch.queueable(true, false, z, z) : "feature off or broken";
        assert !HordeBatch.queueable(true, true, zombie.characters.IsoPlayer.class, z) : "players are drawn in order";
        assert !HordeBatch.queueable(true, true, null, z) : "no character";
    }

    static void platformGate() {
        assert HordeBatch.eligiblePlatform("Linux") && HordeBatch.eligiblePlatform("Windows 11");
        assert !HordeBatch.eligiblePlatform("Mac OS X");
    }

    static void passDirectWhenClosed() {
        assert !HordeBatch.swapOn() : "off by default: the game's debug gate answers false";
        HordeBatch.passEnd();
    }

    static void hordeRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BakeRewrites.hordeSwap(FastTest.bytes("zombie/core/skinnedmodel/model/Model.class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BakeRewrites.hordeDraw(FastTest.bytes("zombie/core/sprite/GenericSpriteRenderState.class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BakeRewrites.hordePass(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = BakeRewrites.charTakeQueued(FastTest.bytes("zombie/core/textures/TextureDraw.class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        byte[] z = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BakeRewrites.hordeSwap(z, cl) == null && BakeRewrites.hordeDraw(z, cl) == null && BakeRewrites.hordePass(z, cl) == null && BakeRewrites.charTakeQueued(z, cl) == null;
    }
}

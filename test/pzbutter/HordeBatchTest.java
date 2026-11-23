package pzbutter;

/** Phase I: horde GPU batching on the game's own instanced pipeline. */
final class HordeBatchTest {
    private HordeBatchTest() {}

    static void run() {
        queueOnlyZombiesInWindow();
        platformGate();
        passDirectWhenClosed();
        hordeRewrites();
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

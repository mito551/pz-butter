package pzbutter;

/** renderJobPace: the limits, that the game's queue is readable, and the rewrite. */
public final class RenderJobPaceTest {
    private RenderJobPaceTest() {}

    public static void run() throws Exception {
        assert RenderJobPace.limitNs(true, 3) == 4.0E6 && RenderJobPace.limitNs(true, 64) == 8.0E6 && RenderJobPace.limitNs(true, 96) == 1.0E7 : "more time when many wait";
        assert RenderJobPace.limitNs(false, 3) == 1.0E7 : "loading runs as stock";
        var f = Class.forName("zombie.core.opengl.RenderThread", false, ClassLoader.getSystemClassLoader()).getDeclaredField("invokeOnRenderQueue_Invoking");
        assert java.util.Collection.class.isAssignableFrom(f.getType()) : "the queue has a size: " + f.getType();
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = RenderJobPace.rewrite(FastTest.bytes(RenderJobPace.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
        byte[] both = TexDeleteLater.rewriteThread(out, cl);
        assert both != null && FastTransform.verifyError(both, cl) == null : "and goes together with texDeleteLater";
    }
}

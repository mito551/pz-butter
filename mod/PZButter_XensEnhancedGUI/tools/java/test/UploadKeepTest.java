package xegfix;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;

/** XEG's own lightHalf on the installed XEG, woven by the real ZombieBuddy: its temporary copy outlives a garbage collection until the next copy. */
final class UploadKeepTest {
    public static void main(String[] args) throws Throwable {
        var g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        PrintStream out = System.out, err = System.err;
        var log = new ByteArrayOutputStream();
        System.setOut(new PrintStream(log, true)); System.setErr(System.out);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("xegfix", UploadKeepTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }

        WeakReference<Object> first = copy();
        System.gc();
        assert first.get() != null : "the copy was collected while the driver may still read it\n" + log;
        WeakReference<Object> second = copy();
        System.gc();
        assert first.get() == null : "only the newest copy is held";
        assert second.get() != null;
        System.out.println("UploadKeepTest ok");
    }

    /** What XEGSceneGL.atlas does: the result goes straight into the upload, nothing else holds it. */
    private static WeakReference<Object> copy() throws Exception {
        var m = Class.forName("xeg.camera.XEGSceneAsset").getDeclaredMethod("lightHalf", ByteBuffer.class, float.class);
        m.setAccessible(true);
        return new WeakReference<>(m.invoke(null, ByteBuffer.allocateDirect(1 << 16), 1f));
    }
}

package pzbutter;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/** texDeleteLater: names wait half a second, in order, and both rewrites. */
public final class TexDeleteLaterTest {
    private TexDeleteLaterTest() {}

    public static void run() {
        TexDeleteLater.resetForTest();
        try {
            List<Integer> gone = new ArrayList<>();
            long[] now = {0};
            IntBuffer b = IntBuffer.wrap(new int[] {7, 8});
            TexDeleteLater.delete(b, () -> now[0], n -> { for (int i : n) gone.add(i); });
            b.put(0, 99);   // the game reuses its buffer
            now[0] = 400_000_000L;
            TexDeleteLater.delete(IntBuffer.wrap(new int[] {9}), () -> now[0], n -> { for (int i : n) gone.add(i); });
            assert gone.isEmpty() : "too early: " + gone;
            now[0] = 500_000_000L;
            TexDeleteLater.delete(IntBuffer.allocate(0), () -> now[0], n -> { for (int i : n) gone.add(i); });
            assert gone.equals(List.of(7, 8)) && TexDeleteLater.waitingForTest() == 1 : "the first two, with their own names: " + gone;
        } finally { TexDeleteLater.resetForTest(); }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] a = TexDeleteLater.rewriteTexture(FastTest.bytes(TexDeleteLater.TEXTURE + ".class"), cl), t = TexDeleteLater.rewriteThread(FastTest.bytes(TexDeleteLater.THREAD + ".class"), cl);
        assert a != null && FastTransform.verifyError(a, cl) == null : "TextureID";
        assert t != null && FastTransform.verifyError(t, cl) == null : "RenderThread";
    }
}

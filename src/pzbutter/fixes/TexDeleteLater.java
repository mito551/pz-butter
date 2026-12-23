package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * texDeleteLater: the game deletes a freed texture's GL name at the end of the frame, while frames that were already prepared may still
 * draw it; the driver may even give the name to a new texture. Names wait half a second first. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class TexDeleteLater {
    private TexDeleteLater() {}

    public static final Guard guard = new Guard("texDeleteLater");
    static final String TEXTURE = "zombie/core/textures/TextureID", THREAD = "zombie/core/opengl/RenderThread";
    static final long WAIT_NS = 500_000_000L;

    private record Batch(long at, int[] names) {}
    private static final ArrayDeque<Batch> waiting = new ArrayDeque<>();

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** In place of GL11.glDeleteTextures(IntBuffer), on the render thread. Public: the rewritten classes call it. */
    public static void delete(IntBuffer names) {
        if (!guard.on) { org.lwjgl.opengl.GL11.glDeleteTextures(names); return; }
        delete(names, System::nanoTime, org.lwjgl.opengl.GL11::glDeleteTextures);
    }

    /** What is old enough goes, then the new names join the queue; at most the names of the last half second and one batch wait. */
    static void delete(IntBuffer names, LongSupplier clock, Consumer<int[]> gl) {
        long now = clock.getAsLong();
        while (!waiting.isEmpty() && now - waiting.peek().at >= WAIT_NS) gl.accept(waiting.poll().names);
        if (names.remaining() == 0) return;
        int[] n = new int[names.remaining()];
        names.duplicate().get(n);
        waiting.add(new Batch(now, n));
    }

    static int waitingForTest() { return waiting.size(); }

    static void resetForTest() { waiting.clear(); }

    private static byte[] rewrite(byte[] classFile, ClassLoader loader, String cls) {
        return Edit.in(classFile, loader, cls, null, Edit.at(1, Edit.call("org/lwjgl/opengl/GL11", "glDeleteTextures", "(Ljava/nio/IntBuffer;)V"),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.TexDeleteLater"), "delete", MethodTypeDesc.ofDescriptor("(Ljava/nio/IntBuffer;)V"))));
    }

    static byte[] rewriteTexture(byte[] b, ClassLoader l) { return rewrite(b, l, TEXTURE); }

    static byte[] rewriteThread(byte[] b, ClassLoader l) { return rewrite(b, l, THREAD); }
}

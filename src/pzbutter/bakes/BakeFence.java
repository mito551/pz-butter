package pzbutter;

import java.util.concurrent.atomic.AtomicInteger;
import org.lwjgl.opengl.GL32;

/**
 * bakeBudgetFence (Plan 33 D5 Beat): a GPU fence after a frame's last chunk bake, looked at when the next swap starts, without
 * waiting. Signalled: the bakes fitted in the frame (+1); not yet: they did not (-1). A frame without bakes gives no sample. The
 * bake budget is paced by these samples, so a slow update step does not lower it. Render thread, except {@link #take}.
 */
final class BakeFence {
    private BakeFence() {}

    static final Guard guard = new Guard("bakeBudgetFence");

    interface Sync { long fence(); boolean signalled(long f); void delete(long f); }

    static Sync gl = new Sync() {
        public long fence() { return GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0); }
        public boolean signalled(long f) { return GL32.glClientWaitSync(f, 0, 0L) != GL32.GL_TIMEOUT_EXPIRED; }
        public void delete(long f) { GL32.glDeleteSync(f); }
    };

    private static long cur, prev;   // this frame's last bake, and the frame before's
    private static final AtomicInteger sample = new AtomicInteger();   // 0 none, 1 fitted, -1 late (stays until read)

    /** After a chunk bake: the frame's fence moves behind it. */
    static void bakeDone() {
        if (cur != 0) gl.delete(cur);
        cur = gl.fence();
    }

    /** Before a swap's waits. */
    @Guarded(value = "guard", check = true)
    static void swapStart() {
        if (prev != 0) {
            int r = gl.signalled(prev) ? 1 : -1;
            gl.delete(prev);
            sample.updateAndGet(v -> v < 0 ? v : r);
        }
        prev = cur;
        cur = 0;
    }

    /** Game thread: the sample since the last call. */
    static int take() { return sample.getAndSet(0); }

    static void reset() { cur = prev = 0; sample.set(0); }
}

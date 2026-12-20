package pzbutter;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLCapabilities;

/**
 * gpuMaxFrames (SPEC 3.8): a fence after each swap; before the next swap the render thread waits (bounded) for the
 * fence gpuMaxFrames swaps back, so at most that many frames are queued for the GPU. Render thread only.
 * gpuWaitAfterSwap (Plan 33 F6) takes the same wait right after the swap instead, so a finished frame is not held back, and waits in
 * short slices, serving the game thread's input requests between them.
 */
final class GpuQueue {
    static final Guard guard = new Guard("gpuMaxFrames");
    static volatile int maxFrames;
    static volatile boolean afterSwapWait;
    static final long SLICE_NS = 200_000L;
    static final long WAIT_NS = 50_000_000L;

    private static long[] fences;
    private static long swapNo;
    private static boolean checked;

    private GpuQueue() {}

    static void init() {
        maxFrames = Settings.num("gpuMaxFrames");
        afterSwapWait = Settings.flag("gpuWaitAfterSwap");
        guard.on = Settings.enabled && maxFrames > 0 && !Settings.forced("gpuMaxFrames");   // number keys don't check the master switch themselves; forced off (modCompat=auto) answers the default 2, which is on
    }

    /** The swap whose fence swap k waits for, or -1. */
    static long waitIndex(long k, int n) { return k - n < 0 ? -1 : k - n; }

    static int slot(long k, int n) { return (int) (k % (n + 1)); }

    /** Before the swap. */
    @Guarded(value = "guard", check = true)
    static void beforeSwap() {
        if (!checked) {
            checked = true;
            GLCapabilities c = GL.getCapabilities();
            if (!c.OpenGL32 && !c.GL_ARB_sync) {
                guard.on = false;
                Log.say("gpuMaxFrames off: no GL sync objects");
                return;
            }
            fences = new long[maxFrames + 1];
        }
        if (fences == null || afterSwapWait) return;
        long w = waitIndex(swapNo, maxFrames);
        if (w < 0) return;
        int s = slot(w, maxFrames);
        if (fences[s] != 0) {
            GL32.glClientWaitSync(fences[s], GL32.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_NS);
            GL32.glDeleteSync(fences[s]);
            fences[s] = 0;
        }
    }

    /** After the swap. */
    @Guarded(value = "guard", check = true)
    static void afterSwap() {
        if (fences == null) return;
        int s = slot(swapNo, maxFrames);
        if (fences[s] != 0) GL32.glDeleteSync(fences[s]);
        fences[s] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        long w = afterSwapWait ? waitAfter(swapNo, maxFrames) : -1;
        swapNo++;
        if (w >= 0) waitServingInput(slot(w, maxFrames));
    }

    /** The fence to wait for right after swap k: the one the wait before swap k + 1 would take. */
    static long waitAfter(long k, int n) { return waitIndex(k + 1, n); }

    /** One slice of a fence wait: true once the fence has signalled. */
    interface Fence { boolean done(long ns); }

    /** Waits for the fence in slices, running between after each unfinished one, for at most boundNs. */
    static boolean sliceWait(Fence fence, long sliceNs, long boundNs, java.util.function.LongSupplier clock, Runnable between) {
        long end = clock.getAsLong() + boundNs;
        while (true) {
            if (fence.done(sliceNs)) return true;
            if (clock.getAsLong() >= end) return false;
            between.run();
        }
    }

    private static void waitServingInput(int s) {
        long sync = fences[s];
        if (sync == 0) return;
        boolean latch = FramePacer.inputGuard.on && FramePacer.latch;
        try {
            if (latch) FramePacer.renderIdle(true);
            int[] flush = {GL32.GL_SYNC_FLUSH_COMMANDS_BIT};   // only the first slice has to flush
            sliceWait(ns -> {
                int r = GL32.glClientWaitSync(sync, flush[0], ns);
                flush[0] = 0;
                return r != GL32.GL_TIMEOUT_EXPIRED;
            }, SLICE_NS, WAIT_NS, System::nanoTime, () -> {
                if (latch && FramePacer.pending()) DeliveryPatches.serveInputRequest();
            });
        } finally {
            if (latch) FramePacer.renderIdle(false);
        }
        GL32.glDeleteSync(sync);
        fences[s] = 0;
    }
}

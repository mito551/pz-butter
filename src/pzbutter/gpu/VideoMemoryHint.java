package pzbutter;

import java.io.File;
import java.nio.file.Files;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.NVXGPUMemoryInfo;

/**
 * videoMemoryHint: when more than 90 % of the graphics card's memory was in use for 30 s, the next main menu says once that the game's own
 * texture compression saves some. Once per installation (a file remembers it), and nothing is ever switched. Silent with compression on.
 * ponytail: needs GL_NVX_gpu_memory_info (NVIDIA, and Mesa on Linux); AMD's Windows driver tells the free memory but not the total.
 */
final class VideoMemoryHint {
    private VideoMemoryHint() {}

    static final Guard guard = Guard.auto("videoMemoryHint");
    private static final long EVERY_NS = 5_000_000_000L;
    private static final int FULL_READINGS = 6;

    static File file = Dirs.state("video-memory-hint.txt");
    static java.util.function.BooleanSupplier compressed = () -> zombie.core.Core.getInstance().getOptionTextureCompression();
    private static long next = System.nanoTime() + EVERY_NS;
    private static int full;
    private static boolean done;

    /** Render thread, after the swap. */
    static void onSwapDone() {
        if (done || System.nanoTime() - next < 0) return;
        next = System.nanoTime() + EVERY_NS;
        if (file.exists() || !GL.getCapabilities().GL_NVX_gpu_memory_info || compressed.getAsBoolean()) { done = true; return; }
        if (!full(GL11.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX), GL11.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX))) return;
        done = true;
        write("wanted");
    }

    /** One reading in KB; true at the sixth in a row with less than a tenth free. */
    static boolean full(int total, int free) {
        full = total > 0 && free * 10L < total ? full + 1 : 0;
        return full >= FULL_READINGS;
    }

    /** For the main menu: true once, when the hint is due. */
    static boolean take() {
        try {
            if (!guard.on || !file.exists() || !Files.readString(file.toPath()).equals("wanted") || compressed.getAsBoolean()) return false;
            return write("shown");   // not written = asked again at every menu: rather not at all
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    private static boolean write(String state) {
        try {
            Files.createDirectories(file.toPath().getParent());
            Files.writeString(file.toPath(), state);
            return true;
        } catch (java.io.IOException e) { return false; }
    }
}

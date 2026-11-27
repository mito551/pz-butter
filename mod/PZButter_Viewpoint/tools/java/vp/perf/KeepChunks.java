package vp.perf;

/**
 * Switching Viewpoint's view (FP.switchView) runs resetCaches, which starts with ChunkCache.clear: every chunk mesh is rebuilt after each toggle.
 * The chunk meshes do not depend on the view. Held (-Dpzbutter.vp.vpKeepChunks=true): ChunkCache.clear is skipped while FP.switchView is running on
 * this thread; any other caller (new game, load) clears as before. Check: toggle the view 5 times (S7), no stale chunk, gpu_mem_mb steady, p99 lower.
 */
public final class KeepChunks {
    private KeepChunks() {}

    public static final Gate gate = Gate.held("vpKeepChunks");
    private static final ThreadLocal<Boolean> SWITCHING = ThreadLocal.withInitial(() -> false);

    public static void enter() { SWITCHING.set(true); }
    public static void exit() { SWITCHING.set(false); }
    public static boolean skipClear() { return gate.on && SWITCHING.get(); }
    public static boolean enabled() { return gate.on; }
}

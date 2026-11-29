package pzbutter;

import java.nio.file.Path;

/**
 * gpuPstateCtx (Plan 33 H2): the amdgpu stable pstate of this process's own context, driven by {@link PstateGovernor} from the p90 of the last
 * second's GPU frame times (GpuTimer's ring). No sysfs write and no root; closing the fd (also at a crash) returns the card to the driver.
 * Runs on its own daemon thread. Off when there is no amdgpu render node, no GPU timer, or the ioctl is refused.
 */
final class GpuPstateCtx {
    private GpuPstateCtx() {}

    static final Guard guard = new Guard("gpuPstateCtx");
    private static volatile Thread thread;

    static void init() {
        guard.arm();
        if (!guard.on) return;
        String node = AmdCtx.renderNode(Path.of("/sys/class/drm"));
        if (node == null) { guard.on = false; Log.say("gpuPstateCtx off: no amdgpu render node"); return; }
        AmdCtx ctx = AmdCtx.open(node);
        if (ctx == null) { guard.on = false; Log.say("gpuPstateCtx off: " + node + " cannot be opened or gives no context"); return; }
        Log.say("gpuPstateCtx on: " + node);
        Thread t = new Thread(() -> run(ctx), "PZButter gpuPstateCtx");
        t.setDaemon(true);
        thread = t;
        t.start();
        Runtime.getRuntime().addShutdownHook(new Thread(ctx::close, "PZButter gpuPstateCtx close"));
    }

    private static void run(AmdCtx ctx) {
        PstateGovernor g = new PstateGovernor();
        int applied = -2;
        long seen = GpuTimer.samples;
        try {
            while (guard.on) {
                Thread.sleep(1000);
                long now = GpuTimer.samples;
                boolean stale = now == seen;
                seen = now;
                int cap = zombie.core.PerformanceSettings.getLockFPS();
                boolean uncapped = zombie.core.PerformanceSettings.instance.isFramerateUncapped() || cap <= 0;
                boolean loading = zombie.gameStates.GameLoadingState.loader != null;
                int r = g.next(stale ? -1 : PstateGovernor.p90(GpuTimer.ring, now), uncapped ? 0 : 1000.0 / cap, uncapped, loading, Vrr.guard.on);
                if (r != applied) {
                    if (!ctx.setPstate(r < 0 ? 0 : PstateGovernor.PSTATE[r])) { guard.on = false; Log.say("gpuPstateCtx off: the pstate ioctl was refused"); break; }
                    applied = r;
                }
            }
        } catch (Throwable t) { guard.on = false; Log.say("gpuPstateCtx off: " + t); }
        finally { ctx.close(); }
    }
}

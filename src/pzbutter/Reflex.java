package pzbutter;

import java.util.concurrent.TimeUnit;

/**
 * reflexSleep (SPEC 3.8, Plan 33 F4): the game thread starts each frame later by what SleepLoop settles on. Slack is how long
 * the frame waited for the render thread ({@link FrameStamps#renderQueueNs}) plus how long the swap blocked beyond the
 * shortest it has recently been, plus the driver queue (a GL_TIMESTAMP from issue to GPU reach); free idle is the limiter's wait.
 * reflexBoost: NVIDIA's "prefer maximum performance" (GPUPowerMizerMode=1) while in a world, set in this process through NVML
 * ({@link Nvml}, no X display or tool needed) or, when NVML is missing, through nvidia-settings; the mode read before is restored
 * on world exit and at JVM shutdown. Both run off the game threads.
 */
final class Reflex {
    static final Guard sleepGuard = new Guard("reflexSleep"), boostGuard = new Guard("reflexBoost");
    /** Render thread writes: how long the last swap blocked beyond its learned non-blocking time. */
    static volatile long lastSlackNs;
    private static long swapFloorNs = Long.MAX_VALUE;
    static final SleepLoop loop = new SleepLoop();
    private static long takenForFrame = -1, idleFrame = -1, idleNs;

    private static volatile Integer savedMode;
    static volatile boolean boosted;

    private Reflex() {}

    static void init() {
        sleepGuard.arm();
        boostGuard.arm();
        if (sleepGuard.on) { PresentLog.guard.on = true; FrameStamps.guard.on = true; }
        if (boostGuard.on) Runtime.getRuntime().addShutdownHook(new Thread(Reflex::restoreNow, "PZButter reflexBoost restore"));
    }

    static long ewma(long prev, long sample) { return prev + (sample - prev) / 8; }

    /** The shortest swap seen, creeping up so that a faster past does not count for ever. */
    static long floor(long floorNs, long swapNs) { return swapNs <= floorNs ? swapNs : floorNs + ((swapNs - floorNs) >> 12); }

    /** Render thread, after each swap. */
    static void onSwap(long swapNs) {
        swapFloorNs = floor(swapFloorNs, swapNs);
        lastSlackNs = swapNs - swapFloorNs;
    }

    static long slackNs() { return lastSlackNs + FrameStamps.renderQueueNs + driverQueueNs; }

    /** Render thread writes: how long the GPU took to reach a stamp after it was issued, a few frames back. */
    static volatile long driverQueueNs;
    private static SwapHold.GpuReady issued;   // render thread
    private static Boolean timerQueries;

    /** Render thread, as a frame's drawing starts. Without timer queries the driver queue stays 0. */
    static void onIssue() {
        if (timerQueries == null) timerQueries = GpuTimer.q.capable();
        if (!timerQueries) return;
        if (issued == null)
            issued = new SwapHold.GpuReady(GpuTimer.q, () -> org.lwjgl.opengl.GL32.glGetInteger64(0x8E28));   // GL_TIMESTAMP
        onIssue(System.nanoTime(), issued);
    }

    static void onIssue(long nowNs, SwapHold.GpuReady r) {
        long queued = r.frame(nowNs, nowNs);   // the stamp's "start" is its issue
        if (queued >= 0) driverQueueNs = queued;
    }

    /** Game thread, from the limiter's check, which asks repeatedly while it waits: the longest wait it sees is the frame's idle. */
    static long take(long sleepLeftNs, long intervalNs) {
        long frame = FrameClock.frameNo;
        if (sleepLeftNs > 0) {
            if (idleFrame != frame) { idleFrame = frame; idleNs = 0; }
            idleNs = Math.max(idleNs, sleepLeftNs);
            return 0;
        }
        if (takenForFrame == frame) return 0;
        takenForFrame = frame;
        long idle = idleFrame == frame ? idleNs : 0;
        loop.frame(slackNs(), idle, intervalNs);
        return Math.min(loop.sleepNs(), idle) + loop.takeDrainNs();   // a frame that did not wait has no room
    }

    // ---- reflexBoost ----

    /** The last line of nvidia-settings -q ... -t as a number, or null. */
    static Integer parseMode(String out) {
        if (out == null) return null;
        String[] lines = out.trim().split("\n");
        try { return Integer.valueOf(lines[lines.length - 1].trim()); }
        catch (NumberFormatException e) { return null; }
    }

    /** Where the PowerMizer mode is read and written: NVML in this process, else the nvidia-settings tool. */
    interface Mode { Integer read(); boolean write(int mode); String name(); }

    private static final Mode SETTINGS = new Mode() {
        public Integer read() { return parseMode(run("-q", "[gpu:0]/GPUPowerMizerMode", "-t")); }
        public boolean write(int mode) { return run("-a", "[gpu:0]/GPUPowerMizerMode=" + mode) != null; }
        public String name() { return "nvidia-settings"; }
    };
    /** Test seam: the backends tried in order. */
    static java.util.List<Mode> modes = java.util.List.of(Nvml.MODE, SETTINGS);
    private static volatile Mode used;

    static void enterWorld() {
        if (!boostGuard.on || boosted) return;
        background(() -> {
            for (Mode b : modes) {
                Integer m = b.read();
                if (m == null) continue;
                savedMode = m;
                used = b;
                if (Settings.flag("reflexBoostAdaptive") && GpuTimer.guard.on) { boosted = true; Log.say("reflexBoost: adaptive through " + b.name()); adaptive(b); return; }
                if (m == 1 || b.write(1)) { held = true; boosted = true; Log.say("reflexBoost: on through " + b.name()); return; }
            }
            boostGuard.on = false;
            Log.say("reflexBoost off: GPUPowerMizerMode can be read neither through NVML nor nvidia-settings");
        });
    }

    static void exitWorld() {
        if (boosted) background(Reflex::restoreNow);
    }

    private static synchronized void restoreNow() {
        Integer m = savedMode;
        if (!boosted || m == null) return;
        boosted = false;
        if (held && m != 1 && used != null) used.write(m);
        held = false;
    }

    // ---- reflexBoostAdaptive ----

    /** Written 1 by us and not yet given back. */
    private static volatile boolean held;

    /** Hold above 70 % of the frame interval; let go after 2 s under 50 %; between the two nothing changes. */
    static final class BoostGate {
        static final double HOLD = 0.70, FREE = 0.50;
        static final long FREE_AFTER_NS = 2_000_000_000L;
        boolean hold;
        private long lowSince = -1;

        boolean next(double gpuMs, double intervalMs, long nowNs) {
            if (gpuMs < 0 || intervalMs <= 0) return hold;       // no sample or no cap: keep what is set
            if (gpuMs > HOLD * intervalMs) { hold = true; lowSince = -1; }
            else if (gpuMs < FREE * intervalMs) {
                if (lowSince < 0) lowSince = nowNs;
                if (hold && nowNs - lowSince >= FREE_AFTER_NS) hold = false;
            } else lowSince = -1;
            return hold;
        }
    }

    private static void adaptive(Mode b) {
        BoostGate gate = new BoostGate();
        Thread t = new Thread(() -> {
            try {
                while (boosted && boostGuard.on) {
                    Thread.sleep(250);
                    int cap = zombie.core.PerformanceSettings.getLockFPS();
                    boolean capped = cap > 0 && !zombie.core.PerformanceSettings.instance.isFramerateUncapped();
                    double ms = GpuTimer.lastGpuMs;
                    boolean want = capped ? gate.next(ms, 1000.0 / cap, System.nanoTime()) : true;   // uncapped: the GPU is the limit, hold
                    if (want != held) {
                        if (want ? b.write(1) : b.write(savedMode)) held = want;
                    }
                }
            } catch (Throwable e) { boostGuard.fail(e); }
        }, "PZButter reflexBoost adaptive");
        t.setDaemon(true);
        t.start();
    }

    private static void background(Runnable r) {
        Thread t = new Thread(() -> { try { r.run(); } catch (Throwable e) { boostGuard.fail(e); } }, "PZButter reflexBoost");
        t.setDaemon(true);
        t.start();
    }

    /** nvidia-settings with args; its stdout, or null on failure. */
    private static String run(String... args) {
        try {
            String[] cmd = new String[args.length + 1];
            cmd[0] = "nvidia-settings";
            System.arraycopy(args, 0, cmd, 1, args.length);
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            // wait first, so a hung nvidia-settings can't block the shutdown hook; its output is a few bytes
            if (!p.waitFor(5, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            return p.exitValue() == 0 ? new String(p.getInputStream().readAllBytes()) : null;
        } catch (Throwable t) {
            return null;
        }
    }
}

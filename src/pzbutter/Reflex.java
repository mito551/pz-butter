package pzbutter;

import java.util.concurrent.TimeUnit;

/**
 * reflexSleep (SPEC 3.8, Plan 33 F4): the game thread starts each frame later by what SleepLoop settles on. Slack is how long
 * the swap blocked beyond the shortest it has recently been; free idle is the limiter's wait.
 * ponytail: the hand-off queue time and the driver queue (GL_TIMESTAMP) are not measured, so the slack reads low and the
 * sleep stays shorter than it could.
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
        if (sleepGuard.on) PresentLog.guard.on = true;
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
        loop.frame(lastSlackNs, idle, intervalNs);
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
                if (m == 1 || b.write(1)) { boosted = true; Log.say("reflexBoost: on through " + b.name()); return; }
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
        if (m != 1 && used != null) used.write(m);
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

package pzbutter;

import java.util.concurrent.TimeUnit;

/**
 * reflexBoost (SPEC 3.8, Plan 33 F8): NVIDIA's "prefer maximum performance" (GPUPowerMizerMode=1) while in a world,
 * set in this process through NVML ({@link Nvml}, no X display or tool needed) or, when NVML is missing, through
 * nvidia-settings; the mode read before is restored on world exit and at JVM shutdown. Runs off the game threads.
 */
final class ReflexBoost {
    static final Guard guard = new Guard("reflexBoost");

    private static volatile Integer savedMode;
    static volatile boolean boosted;
    private static volatile boolean held;

    private ReflexBoost() {}

    static void init() {
        guard.arm();
        if (guard.on) Threads.onExit(ReflexBoost::restoreNow, "PZButter reflexBoost restore");
    }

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
        if (!guard.on || boosted) return;
        background(() -> {
            for (Mode b : modes) {
                Integer m = b.read();
                if (m == null) continue;
                savedMode = m;
                used = b;
                if (Settings.flag("reflexBoostAdaptive") && GpuTimer.guard.on) { boosted = true; Log.say("reflexBoost: adaptive through " + b.name()); adaptive(b); return; }
                if (m == 1 || b.write(1)) { held = true; boosted = true; Log.say("reflexBoost: on through " + b.name()); return; }
            }
            guard.on = false;
            Log.say("reflexBoost off: GPUPowerMizerMode can be read neither through NVML nor nvidia-settings");
        });
    }

    static void exitWorld() {
        if (boosted) background(ReflexBoost::restoreNow);
    }

    private static synchronized void restoreNow() {
        Integer m = savedMode;
        if (!boosted || m == null) return;
        boosted = false;
        if (held && m != 1 && used != null) used.write(m);
        held = false;
    }

    /** Hold above 70 % of the frame interval; let go after 2 s under 50 %; between the two nothing changes. */
    static final class BoostGate {
        static final double HOLD = 0.70, FREE = 0.50;
        static final long FREE_AFTER_NS = 2_000_000_000L;
        boolean hold;
        private long lowSince = -1;

        boolean next(double gpuMs, double intervalMs, long nowNs) {
            if (gpuMs < 0 || intervalMs <= 0) return hold;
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
        Thread t = Threads.daemon(() -> {
            try {
                while (boosted && guard.on) {
                    Thread.sleep(250);
                    int cap = zombie.core.PerformanceSettings.getLockFPS();
                    boolean capped = cap > 0 && !zombie.core.PerformanceSettings.instance.isFramerateUncapped();
                    double ms = GpuTimer.lastGpuMs;
                    boolean want = capped ? gate.next(ms, 1000.0 / cap, System.nanoTime()) : true;
                    if (want != held) {
                        if (want ? b.write(1) : b.write(savedMode)) held = want;
                    }
                }
            } catch (Throwable e) { guard.fail(e); }
        }, "PZButter reflexBoost adaptive");
        t.start();
    }

    private static void background(Runnable r) {
        Thread t = Threads.daemon(() -> { try { r.run(); } catch (Throwable e) { guard.fail(e); } }, "PZButter reflexBoost");
        t.start();
    }

    private static String run(String... args) {
        try {
            String[] cmd = new String[args.length + 1];
            cmd[0] = "nvidia-settings";
            System.arraycopy(args, 0, cmd, 1, args.length);
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(5, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            return p.exitValue() == 0 ? new String(p.getInputStream().readAllBytes()) : null;
        } catch (Throwable t) {
            return null;
        }
    }
}

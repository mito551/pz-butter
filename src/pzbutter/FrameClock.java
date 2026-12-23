package pzbutter;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/**
 * Frame clock: times each GameWindow.frameStep. frameStep runs once per frame; the frame limiter's wait is
 * outside it, so the interval (start to start) is the frame time and the step is the work. The optional log
 * goes through a LogSink. Only the first thread that calls enter() is measured.
 */
public final class FrameClock {
    public static volatile boolean on;
    public static volatile Thread mainThread;
    public static long frameNo;
    public static long frameStartNs;   // nanoTime at the start of the current (or last) frame
    public static double intervalMs, stepMs, cpuMs;

    static long logLimit = 50L << 20;
    static LogSink log;   // nullable; close() declares IOException
    private static final Window attrWindow = new Window(60_000L);

    private static final ThreadMXBean MX = mx();
    private static final boolean CPU = MX != null && MX.isCurrentThreadCpuTimeSupported() && MX.isThreadCpuTimeEnabled();

    private static long startNs, startCpu, prevStartNs;
    private static boolean armed, havePrev;
    static final Guard guard = new Guard("frame clock", () -> { on = false; closeLog(); });

    private FrameClock() {}

    private static ThreadMXBean mx() {
        try { return ManagementFactory.getThreadMXBean(); } catch (Throwable t) { return null; }
    }

    @Guarded("guard")
    static void init() {
        // C-383: a stock arm (enabled=false) still needs the clock: it names the main thread, which the harness ticks check.
        on = Settings.enabled || Settings.frameLog || Settings.flag("devAutoContinue");
        guard.on = on;
        if (on && Settings.frameLog) openLog(Dirs.out("frames.out"));
        if (on) PerfProfile.init();
    }

    /** C-285: only pay getCurrentThreadCpuTime (a Wine server IPC call under Proton) when a consumer actually reads cpuMs. */
    private static boolean wantCpu() {
        return CPU && (log != null || Telemetry.guard.on || Telemetry.jfr);
    }

    public static void enter() {
        if (Cores.guard.on) try { Cores.pinOnce(); } catch (Throwable t) { Cores.guard.fail(t); }
        if (!on) return;
        try {
            Thread t = Thread.currentThread();
            Thread m = mainThread;
            if (m == null) mainThread = m = t;
            if (m != t) return;
            armed = true;
            frameStartNs = startNs = System.nanoTime();
            FrameBudget.frameStart(startNs);
            // C-300: a multi-second gap with no player is a state change (boot to menu, the woven save), not a frame: drop it
            if (havePrev && startNs - prevStartNs > 5_000_000_000L && zombie.characters.IsoPlayer.getInstance() == null) havePrev = false;
            if (havePrev) intervalEnded(startNs);
            startCpu = wantCpu() ? MX.getCurrentThreadCpuTime() : -1L;
        } catch (Throwable t) { guard.fail(t); }
    }

    public static void exit() {
        if (!on) return;
        try {
            if (!armed || Thread.currentThread() != mainThread) return;
            armed = false;
            long step = System.nanoTime() - startNs;
            long cpu = startCpu >= 0 ? MX.getCurrentThreadCpuTime() - startCpu : step;
            long interval = havePrev ? startNs - prevStartNs : 0;
            prevStartNs = startNs;
            havePrev = true;
            end(interval, step, cpu);
        } catch (Throwable t) { guard.fail(t); }
    }

    static void end(long intervalNs, long stepNs, long cpuNs) {
        if (!on) return;
        try {
            frameNo++;
            intervalMs = intervalNs / 1e6;
            stepMs = stepNs / 1e6;
            if (UiRetain.emaBudget) try { UiRetain.stepEnded(stepNs); } catch (Throwable t) { UiRetain.fail(t); }
            cpuMs = cpuNs / 1e6;
            LogSink s = log;
            if (s != null) {
                long now = System.currentTimeMillis();
                s.begin(now).num(frameNo).ms(intervalNs).ms(stepNs).ms(cpuNs).end(now);
            }
            if (ArrivalBurst.guard.on) ArrivalBurst.frameEnd();
            if (PerfProfile.active) PerfProfile.frameEnd(intervalNs, frameStartNs + stepNs);
            GpuTimer.tickOverTarget();
            HostMemGovernor.tick(frameStartNs);
            ChunkPreRead.tick(frameStartNs);
            DrivingJoinFast.flushPendingWake();
            GhostChunk.drainHydration();
            ZeroAllocArena.frameEnd();
            if (frameNo == 120) ModMegapack.scheduleBackgroundBuild();
        } catch (Throwable t) { guard.fail(t); }
        try {   // telemetry has its own guard: its faults must not switch the frame clock off
            FrameWindow.add(intervalNs);
            FrameFeed.frame(intervalNs, stepNs, System.currentTimeMillis());
            AllocGc.frameEnd();
            if (Telemetry.guard.on || StallCapture.guard.on) FrameGap.add(intervalNs, System.currentTimeMillis());
            if (Telemetry.jfr) Telemetry.jfrFrame(frameNo, intervalMs, cpuMs);
        } catch (Throwable t) { Telemetry.guard.fail(t); }
    }

    /**
     * The next frame's start closes the interval that began at the previous one: its work and the wait after it, which is
     * what makes a frame a spike. The spans collected since the last call are exactly that window's.
     */
    private static void intervalEnded(long nowNs) {
        try {
            long ns = nowNs - prevStartNs;
            long now = System.currentTimeMillis();
            SpikeContext.onFrame(now, frameNo, ns / 1e6);
            if (!Spans.guard.on) return;
            if (attrWindow.due(now) != Window.NOT_DUE) {
                for (String line : SpikeAttribution.minuteLines()) {
                    Log.say(line);
                    if (Settings.frameLog) {
                        java.nio.file.Path f = SpikeContext.spikesPath;
                        if (f == null) f = Dirs.out("spikes.out").toPath();
                        LogSink.append(f.toFile(), now + " " + line);
                    }
                }
            }
            SpikeAttribution.frame(prevStartNs, nowNs, now, frameNo);
        } catch (Throwable t) { Telemetry.guard.fail(t); }
    }

    static void openLog(File f) {
        try {
            closeLog();
            log = new LogSink(f, logLimit);
        } catch (Throwable t) {
            log = null;
            Log.say("frame log not opened: " + t);
        }
    }

    static void flush() {
        try {
            LogSink s = log;
            if (s != null) s.flushBuf();
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void closeLog() {
        LogSink s = log;
        log = null;
        if (s != null) try { s.close(); } catch (Throwable ignored) { }
    }

}

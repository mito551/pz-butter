package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * stallCapture (ZF 13.5): a rolling, disk-backed JFR recording keeps the last 45 s of stacks and pauses, so a stall of a
 * second or more can be dumped after it happened. JFR classes load only inside startJfr(), as in GcPauses.
 */
final class StallCapture {
    private StallCapture() {}

    static final Guard guard = new Guard("stallCapture");

    private static final long MIN_GAP_MS = 1000, MIN_SPACING_MS = 60_000;
    private static int slot = -1;
    private static long lastDumpMs;

    static void init() {
        try {
            guard.arm();
            if (guard.on) start();
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static boolean start() {
        if (!guard.on && !Settings.flag("stallCapture")) return false;
        try {
            Class.forName("jdk.jfr.Recording");
        } catch (Throwable t) {
            Log.say("rolling stall profile off: no jdk.jfr in this runtime");
            guard.on = false;
            return false;
        }
        try {
            return startJfr();
        } catch (Throwable t) {
            Log.say("rolling stall profile off: " + t);
            guard.on = false;
            return false;
        }
    }

    static void stop() {
        try {
            stopJfr();
        } catch (Throwable ignored) { }
    }

    static boolean shouldDump(double gapMs, long nowMs, long lastDumpMs) {
        return gapMs >= MIN_GAP_MS && nowMs - lastDumpMs >= MIN_SPACING_MS;
    }

    static int nextSlot(int last) {
        return last < 0 || last >= 3 ? 0 : last + 1;
    }

    /** Called by the telemetry worker with FrameGap's longest gap; never consumes the gap counters. */
    static void offer(long gapEndEpochMs, double gapMs) {
        if (jfrRecording() == null) return;
        long now = System.currentTimeMillis();
        if (!shouldDump(gapMs, now, lastDumpMs)) return;
        lastDumpMs = now;
        Log.say(dump(Dirs.out("stall").toPath(), gapEndEpochMs, gapMs));
    }

    static String dump(Path dir, long endEpochMs, double durationMs) {
        slot = nextSlot(slot);
        String name = "stall-" + slot + ".jfr";
        Path tmp = null;
        try {
            Files.createDirectories(dir);
            tmp = dir.resolve("stall-" + ProcessHandle.current().pid() + "-" + System.nanoTime() + ".tmp");
            if (!dumpJfr(tmp)) throw new IllegalStateException("no recording");
            Files.move(tmp, dir.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return "stall profile end_ms=" + endEpochMs + " duration_ms=" + Math.round(durationMs) + " file=" + name;
        } catch (Throwable t) {
            if (tmp != null) try { Files.deleteIfExists(tmp); } catch (Throwable ignored) { }
            return "stall profile unavailable: " + t;
        }
    }

    // ---- JFR, behind a Class.forName in start() ----

    private static Object recording;

    private static Object jfrRecording() { return recording; }

    private static boolean startJfr() {
        if (recording != null) return true;
        jdk.jfr.Recording r = new jdk.jfr.Recording();
        r.setToDisk(true);
        r.setMaxAge(java.time.Duration.ofSeconds(45));
        r.setMaxSize(64L << 20);
        r.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(20));
        r.enable("jdk.NativeMethodSample").withPeriod(java.time.Duration.ofMillis(20));
        for (String e : new String[] {"jdk.JavaMonitorEnter", "jdk.JavaMonitorWait", "jdk.ThreadPark", "jdk.FileRead", "jdk.FileWrite",
                "jdk.SocketRead", "jdk.SocketWrite"})
            r.enable(e).withThreshold(java.time.Duration.ofMillis(50)).withStackTrace();
        r.enable("jdk.GCPhasePause").withThreshold(java.time.Duration.ofMillis(25));
        r.enable("jdk.GarbageCollection");
        r.start();
        recording = r;
        Log.say("rolling stall profile active");
        return true;
    }

    private static void stopJfr() {
        Object o = recording;
        recording = null;
        if (o instanceof jdk.jfr.Recording r) r.close();
    }

    private static boolean dumpJfr(Path to) throws java.io.IOException {
        Object o = recording;
        if (!(o instanceof jdk.jfr.Recording r)) return false;
        r.dump(to);
        return true;
    }
}

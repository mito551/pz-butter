package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * hostMemGovernor: swap-free host memory governor reading Linux /proc/meminfo & /proc/pressure/memory
 * (including Wine/Proton Z:\proc\... paths). When host MemAvailable drops below 1536 MiB or memory PSI rises,
 * trims off-heap caches (DirectBufFast slabs, FileKnobs dynamic cap, registered listeners) without ever calling System.gc().
 */
public final class HostMemGovernor {
    private HostMemGovernor() {}

    static final Guard guard = new Guard("hostMemGovernor");

    enum Level { NORMAL, TIGHT, CRITICAL }

    record Sample(long memAvailMb, long memTotalMb, long swapUsedMb, double psiAvg10) {}

    static final long POLL_NS = 500_000_000L;
    static final long TIGHT_AVAIL_MB = 1536L;
    static final long CRITICAL_AVAIL_MB = 768L;
    static final long RECOVER_AVAIL_MB = 2048L;
    static final double TIGHT_PSI = 2.0;
    static final double CRITICAL_PSI = 10.0;
    static final double RECOVER_PSI = 1.0;

    static volatile Path meminfoPath = detectPath("/proc/meminfo", "Z:\\proc\\meminfo");
    static volatile Path psiPath = detectPath("/proc/pressure/memory", "Z:\\proc\\pressure\\memory");

    private static volatile Level level = Level.NORMAL;
    private static volatile long lastPollNs;
    private static final List<Consumer<Level>> LISTENERS = new CopyOnWriteArrayList<>();

    static void init() {
        guard.arm();
        level = Level.NORMAL;
        lastPollNs = 0L;
    }

    static Level level() { return level; }

    static void addListener(Consumer<Level> listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    static void clearListenersForTest() { LISTENERS.clear(); }

    private static Path detectPath(String linux, String wine) {
        Path p = Path.of(linux);
        if (Files.isReadable(p)) return p;
        Path w = Path.of(wine);
        if (Files.isReadable(w)) return w;
        return null;
    }

    /** Pure level assessment with hysteresis between TIGHT and NORMAL. */
    static Level assess(Level prev, long memAvailMb, double psiAvg10) {
        if (memAvailMb < 0L) return Level.NORMAL;
        if (memAvailMb < CRITICAL_AVAIL_MB || psiAvg10 >= CRITICAL_PSI) return Level.CRITICAL;
        if (memAvailMb < TIGHT_AVAIL_MB || psiAvg10 >= TIGHT_PSI) return Level.TIGHT;
        if (prev != Level.NORMAL && (memAvailMb < RECOVER_AVAIL_MB || psiAvg10 >= RECOVER_PSI)) return Level.TIGHT;
        return Level.NORMAL;
    }

    static Sample parse(String meminfo, String psi) {
        long availKb = -1L, totalKb = -1L, swapTotalKb = 0L, swapFreeKb = 0L;
        if (meminfo != null) {
            for (String line : meminfo.split("\n")) {
                if (line.startsWith("MemAvailable:")) availKb = parseKb(line);
                else if (line.startsWith("MemTotal:")) totalKb = parseKb(line);
                else if (line.startsWith("SwapTotal:")) swapTotalKb = parseKb(line);
                else if (line.startsWith("SwapFree:")) swapFreeKb = parseKb(line);
            }
        }
        double avg10 = 0.0;
        if (psi != null) {
            for (String line : psi.split("\n")) {
                if (line.startsWith("some ")) {
                    avg10 = parsePsiAvg10(line);
                    break;
                }
            }
        }
        long availMb = availKb >= 0 ? availKb / 1024L : -1L;
        long totalMb = totalKb >= 0 ? totalKb / 1024L : -1L;
        long swapUsedMb = Math.max(0L, swapTotalKb - swapFreeKb) / 1024L;
        return new Sample(availMb, totalMb, swapUsedMb, avg10);
    }

    private static long parseKb(String line) {
        int i = line.indexOf(':');
        if (i < 0) return -1L;
        String s = line.substring(i + 1).trim();
        int sp = s.indexOf(' ');
        if (sp > 0) s = s.substring(0, sp);
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return -1L; }
    }

    private static double parsePsiAvg10(String line) {
        int i = line.indexOf("avg10=");
        if (i < 0) return 0.0;
        String s = line.substring(i + 6);
        int sp = s.indexOf(' ');
        if (sp > 0) s = s.substring(0, sp);
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0.0; }
    }

    static Sample readSample() {
        Path mp = meminfoPath;
        if (mp == null) return null;
        try {
            String mem = Files.readString(mp);
            Path pp = psiPath;
            String psi = pp != null && Files.isReadable(pp) ? Files.readString(pp) : null;
            return parse(mem, psi);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Called cheaply from FrameClock at most every 500 ms. Never throws, never calls System.gc(). */
    static void tick(long nowNs) {
        if (!guard.on || meminfoPath == null) return;
        if (lastPollNs != 0L && nowNs - lastPollNs < POLL_NS) return;
        lastPollNs = nowNs;
        try {
            Sample s = readSample();
            if (s == null || s.memAvailMb() < 0L) return;
            apply(s);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static void apply(Sample s) {
        Level prev = level;
        Level next = assess(prev, s.memAvailMb(), s.psiAvg10());
        level = next;
        if (next != prev) {
            Log.fmt("hostMemGovernor: %s (avail %d MiB, swap used %d MiB, psi %.2f)",
                next, s.memAvailMb(), s.swapUsedMb(), s.psiAvg10());
        }
        switch (next) {
            case CRITICAL -> {
                FileKnobs.setDynamicCapMb(64);
                DirectBufFast.trim(0L);
            }
            case TIGHT -> {
                FileKnobs.setDynamicCapMb(128);
                DirectBufFast.trim(16L << 20);
            }
            case NORMAL -> {
                if (prev != Level.NORMAL) FileKnobs.setDynamicCapMb(0);
            }
        }
        if (next != Level.NORMAL || prev != Level.NORMAL) {
            for (Consumer<Level> l : LISTENERS) {
                try { l.accept(next); } catch (Throwable ignored) {}
            }
        }
    }
}

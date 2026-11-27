package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host readings (ZF 13.1, VPMC 5 reading): RSS, swap, available RAM, PSI, and the commit left on Windows. Nothing here reacts. */
final class HostMem {
    private HostMem() {}

    record Sample(long rssKb, long swapKb, long availKb, int psiSome10Milli, long commitLeftMb) {}

    private static long field(String text, String name) {
        try {
            for (String l : text.split("\n")) {
                if (!l.startsWith(name + ":")) continue;
                String d = l.substring(name.length() + 1).trim();
                int sp = d.indexOf(' ');
                return Long.parseLong(sp < 0 ? d : d.substring(0, sp));
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    static long parseStatus(String text, String field) { return field(text, field); }

    static long parseMeminfo(String text) { return field(text, "MemAvailable"); }

    static int parsePsi(String text) {
        try {
            for (String l : text.split("\n")) {
                if (!l.startsWith("some ")) continue;
                for (String t : l.split(" ")) if (t.startsWith("avg10=")) return (int) Math.round(Double.parseDouble(t.substring(6)) * 1000);
            }
        } catch (Throwable ignored) { }
        return -1;
    }

    private static String read(String p) {
        try { return Files.readString(Path.of(p)); } catch (Throwable t) { return ""; }
    }

    /** Worker thread. Linux reads three /proc files; Windows fills only the commit left; others use free RAM plus free swap. */
    static Sample sample() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
        long commit = -1;
        try {
            if (java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
                commit = (windows ? os.getFreeSwapSpaceSize() : os.getFreeMemorySize() + os.getFreeSwapSpaceSize()) >> 20;
        } catch (Throwable ignored) { }
        if (windows) return new Sample(-1, -1, -1, -1, commit);
        String status = read("/proc/self/status");
        return new Sample(parseStatus(status, "VmRSS"), parseStatus(status, "VmSwap"), parseMeminfo(read("/proc/meminfo")), parsePsi(read("/proc/pressure/memory")), commit);
    }

    /** A line when the commit left falls under 1536 MiB, or recovers to 2560 MiB; the caller keeps wasLow. */
    static String warn(Sample s, boolean wasLow) {
        if (s.commitLeftMb() < 0) return null;
        if (!wasLow && s.commitLeftMb() < 1536) return "low OS commit: " + s.commitLeftMb() + " MiB left" + (s.rssKb() < 0 ? "; raise the Windows pagefile" : "");   // only a Windows sample has no /proc reading
        if (wasLow && s.commitLeftMb() >= 2560) return "OS commit recovered: " + s.commitLeftMb() + " MiB";
        return null;
    }
}

package pzbutter;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The busiest threads by CPU over the last interval (VPMC 6). Runs on the telemetry worker, never in a frame. */
final class ThreadCpu {
    private ThreadCpu() {}

    private static final Map<Long, Long> prev = new HashMap<>();
    private static long prevWallNs;

    static String top(long[] ids, String[] names, long[] cpuNowNs, Map<Long, Long> prevNs, long wallNs) {
        List<String> texts = new ArrayList<>();
        List<double[]> keys = new ArrayList<>();   // {pct, index into texts}
        Set<Long> live = new HashSet<>();
        for (int i = 0; i < ids.length; i++) {
            live.add(ids[i]);
            Long p = prevNs.put(ids[i], cpuNowNs[i]);
            if (p == null || cpuNowNs[i] < 0 || wallNs <= 0) continue;
            double pct = 100.0 * (cpuNowNs[i] - p) / wallNs;
            if (pct < 0.5) continue;
            String n = names[i] == null ? "?" : names[i];
            if (n.endsWith(" Thread")) n = n.substring(0, n.length() - 7);
            if (n.length() > 14) n = n.substring(0, 14);
            texts.add(String.format(Locale.ROOT, "%s=%d%%", n, Math.round(pct)));
            keys.add(new double[] {pct, texts.size() - 1});
        }
        prevNs.keySet().retainAll(live);
        if (keys.isEmpty()) return "threads=all idle";
        keys.sort((a, b) -> Double.compare(b[0], a[0]));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(4, keys.size()); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(texts.get((int) keys.get(i)[1]));
        }
        return sb.toString();
    }

    /** Worker thread: gathers the arguments from the thread bean. "threads=n/a" when CPU time is unsupported. */
    static synchronized String sample() {
        try {
            java.lang.management.ThreadMXBean mx = ManagementFactory.getThreadMXBean();
            if (!mx.isThreadCpuTimeSupported() || !mx.isThreadCpuTimeEnabled()) return "threads=n/a";
            long[] ids = mx.getAllThreadIds();
            ThreadInfo[] infos = mx.getThreadInfo(ids);
            long[] cpu = new long[ids.length];
            String[] names = new String[ids.length];
            for (int i = 0; i < ids.length; i++) {
                cpu[i] = mx.getThreadCpuTime(ids[i]);
                names[i] = infos[i] == null ? null : infos[i].getThreadName();
            }
            long now = System.nanoTime();
            long wall = prevWallNs == 0 ? 0 : now - prevWallNs;
            prevWallNs = now;
            return "threads=" + ids.length + " " + top(ids, names, cpu, prev, wall);
        } catch (Throwable t) { return "threads=n/a"; }
    }
}

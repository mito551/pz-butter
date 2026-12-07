package pzbutter;

import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;

/**
 * Diagnostic (C-176), on only with -Dpzbutter.diag.hang=SECONDS: a game under Proton cannot be reached by jstack, so a daemon thread (needs frameLog, which counts the frames) dumps every
 * thread (full stack, the lock it waits for and who owns it, the monitors it holds, any deadlock) to Zomboid/pzbutter/hang.txt when the frame
 * counter has not moved for that long after the first frame, then again 5 s later. Never throws.
 */
final class HangDump {
    private HangDump() {}

    static void maybeStart() {
        String v = System.getProperty("pzbutter.diag.hang");
        if (v == null) return;
        try {
            long secs = Long.parseLong(v.trim());
            Threads.daemon(() -> watch(secs), "PZButter hang dump").start();
            Log.say("hang dump on: " + secs + " s without a frame");
        } catch (Throwable t) { Log.say("hang dump " + t); }
    }

    private static void watch(long secs) {
        try {
            long seen = -1, since = System.nanoTime();
            while (true) {
                Thread.sleep(1000);
                long n = FrameClock.frameNo;
                if (n != seen) { seen = n; since = System.nanoTime(); continue; }
                if (n > 0 && System.nanoTime() - since >= secs * 1_000_000_000L) break;
            }
            dump("frame " + seen + " stalled for " + secs + " s");
            Thread.sleep(5000);
            dump("5 s later, frame " + FrameClock.frameNo);
        } catch (Throwable t) { try { Log.say("hang dump " + t); } catch (Throwable ignored) { } }
    }

    static void dump(String why) {
        try (PrintWriter w = new PrintWriter(new java.io.FileWriter(Dirs.out("hang.txt"), true))) {
            w.println("=== " + why + " at " + java.time.Instant.now());
            var mx = ManagementFactory.getThreadMXBean();
            long[] dead = mx.findDeadlockedThreads();
            w.println("deadlocked: " + (dead == null ? "none" : java.util.Arrays.toString(dead)));
            for (ThreadInfo ti : mx.dumpAllThreads(true, true)) {
                w.println("\"" + ti.getThreadName() + "\" id=" + ti.getThreadId() + " " + ti.getThreadState()
                    + (ti.getLockName() != null ? " waiting on " + ti.getLockName() + (ti.getLockOwnerName() != null ? " owned by \"" + ti.getLockOwnerName() + "\"" : "") : ""));
                for (var m : ti.getLockedMonitors()) w.println("   holds monitor " + m + " at depth " + m.getLockedStackDepth());
                for (var l : ti.getLockedSynchronizers()) w.println("   holds " + l);
                for (StackTraceElement e : ti.getStackTrace()) w.println("   at " + e);
            }
            w.println();
        } catch (Throwable t) { try { Log.say("hang dump " + t); } catch (Throwable ignored) { } }
    }
}

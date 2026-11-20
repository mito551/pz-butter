package pzbutter;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * bootSampler (Plan 30 Task 2, spec 6.11.5): from premain until the world's first frame (at most 900 s) the main
 * thread's stack is read every 50 ms and written to Zomboid/pzbutter/bootstacks.out. Lines: {@code s <ms> <frames>}
 * (leaf first, at most 24 frames) and {@code m <ms> <name>}. tools/bootstacks.py reads the file.
 */
public final class BootSampler {
    private BootSampler() {}

    static final Guard guard = new Guard("bootSampler");
    static final int MAX_FRAMES = 24;
    static final long PERIOD_MS = 50, MAX_MS = 900_000;

    private static final Object LOCK = new Object();
    private static BufferedWriter out;
    private static volatile boolean stopped = true;
    private static volatile Thread target;
    private static long t0;
    private static final java.util.Set<String> marked = new java.util.HashSet<>();

    static String sampleLine(long ms, StackTraceElement[] stack) {
        StringBuilder sb = new StringBuilder("s ").append(ms).append(' ');
        for (int i = 0; i < Math.min(stack.length, MAX_FRAMES); i++) {
            if (i > 0) sb.append(';');
            sb.append(stack[i].getClassName()).append('.').append(stack[i].getMethodName());
        }
        return sb.toString();
    }

    static String markLine(long ms, String name) { return "m " + ms + " " + name; }

    /** Called in premain with the main thread. Key off: no thread, no file. Never throws. */
    static void start(Thread main) {
        try {
            if (!guard.arm()) return;
            File f = Dirs.out("bootstacks.out");
            f.getParentFile().mkdirs();
            synchronized (LOCK) {
                out = Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8);
                t0 = System.nanoTime();
                stopped = false;
            }
            mark("premain");
            target = main;
            Thread t = new Thread(BootSampler::loop, "PZButter bootSampler");
            t.setDaemon(true);
            t.setPriority(Thread.MAX_PRIORITY);
            t.start();
        } catch (Throwable t) { guard.fail(t); stopped = true; }
    }

    private static long ms() { return (System.nanoTime() - t0) / 1_000_000; }

    private static void loop() {
        try {
            while (!stopped && ms() < MAX_MS) {
                Thread.sleep(PERIOD_MS);
                StackTraceElement[] st = target.getStackTrace();
                synchronized (LOCK) {
                    if (stopped) break;
                    out.write(sampleLine(ms(), st));
                    out.newLine();
                }
            }
        } catch (Throwable t) { guard.fail(t); }
        stop();
    }

    /** One line, flushed. The first call of each name counts; "world.enter" stops the sampler. */
    public static void mark(String name) {
        if (stopped) return;
        try {
            synchronized (LOCK) {
                if (stopped) return;
                if (name.equals("premain") || target == null) { /* start() sets the target */ } else target = Thread.currentThread();   // the loading runs on whichever thread reaches the next mark
                if (!marked.add(name)) return;
                out.write(markLine(ms(), name));
                out.newLine();
                out.flush();
            }
            if (name.equals("world.enter")) stop();
        } catch (Throwable t) { guard.fail(t); }
    }

    private static void stop() {
        synchronized (LOCK) {
            if (stopped && out == null) return;
            stopped = true;
            try { if (out != null) { out.flush(); out.close(); } } catch (IOException ignored) {}
            out = null;
        }
    }

    static Thread target() { return target; }

    static boolean stoppedForTest() { return stopped; }

    /** Tests: a sampler with no thread, writing to w. */
    static void openForTest(java.io.Writer w, Thread main) {
        synchronized (LOCK) {
            out = new BufferedWriter(w);
            t0 = System.nanoTime();
            stopped = false;
            target = main;
            marked.clear();
        }
    }
}

package pzbutter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * modClassReadAhead (C-269, Plan 11 Task 3): the Java mods' classes are loaded (not initialised) on a background thread at the first frame,
 * so the game thread finds them already defined when play needs them. A class is read with {@code Class.forName(name, false, loader)}: no static
 * initialiser runs early. Budgets: 15 s, 700 MiB free heap (checked every 100 classes), 8,000 classes; a machine with 2 or fewer cores does not
 * start it. Skipped: META-INF/, package-info, module-info and ZombieBuddy's own classes. Never throws.
 */
public final class ClassReadAhead {
    private ClassReadAhead() {}

    /** The stop conditions; the two suppliers are the test seam (nanoTime, free heap bytes). */
    record Budget(long maxNs, long minFreeBytes, int maxClasses, LongSupplier clock, LongSupplier freeBytes) {
        static Budget stock() {
            Runtime rt = Runtime.getRuntime();
            return new Budget(15_000_000_000L, 700L << 20, 8000, System::nanoTime,
                () -> rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()));
        }
    }

    /** The class names of the jars in order, without the entries the read-ahead skips. */
    static List<String> names(List<Path> jars) {
        List<String> out = new ArrayList<>();
        for (Path jar : jars) {
            try (ZipFile z = new ZipFile(jar.toFile())) {
                for (var e = z.entries(); e.hasMoreElements(); ) {
                    ZipEntry ze = e.nextElement();
                    String n = ze.getName();
                    if (ze.isDirectory() || !n.endsWith(".class") || n.startsWith("META-INF/") || n.startsWith("me/zed_0xff/zombie_buddy/")) continue;
                    String base = n.substring(n.lastIndexOf('/') + 1);
                    if (base.equals("package-info.class") || base.equals("module-info.class")) continue;
                    out.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            } catch (IOException | RuntimeException ex) { /* an unreadable jar adds nothing */ }
        }
        return out;
    }

    /** Reads the classes in order until a budget ends it; the result line names how many and why it stopped. */
    static String run(List<String> names, ClassLoader cl, Budget b) {
        long t0 = b.clock().getAsLong();
        int done = 0, failed = 0;
        String why = "all read";
        for (String n : names) {
            if (done + failed >= b.maxClasses()) { why = "class budget"; break; }
            if (b.clock().getAsLong() - t0 > b.maxNs()) { why = "time budget"; break; }
            if ((done + failed) % 100 == 0 && b.freeBytes().getAsLong() < b.minFreeBytes()) { why = "free heap below the floor"; break; }
            try { Class.forName(n, false, cl); done++; }
            catch (Throwable t) { failed++; }   // a class whose parent is missing: the game would not load it either
        }
        return "modClassReadAhead: " + done + " classes read, " + failed + " not loadable, " + (b.clock().getAsLong() - t0) / 1_000_000 + " ms, " + why;
    }

    /** First frame (main thread): starts the background read when the key is on and the machine has more than 2 cores. Never throws. */
    static void start() {
        try {
            if (!Settings.flag("modClassReadAhead") || Runtime.getRuntime().availableProcessors() <= 2) return;
            List<Path> jars = new ArrayList<>();
            for (ModJars.State s : ModJars.zbStates()) if (Boolean.TRUE.equals(s.decision()) && s.jar() != null) jars.add(s.jar());
            if (jars.isEmpty()) return;
            Thread t = Threads.daemon(() -> {
                try { Log.say(run(names(jars), ClassLoader.getSystemClassLoader(), Budget.stock())); }
                catch (Throwable ex) { Log.say("modClassReadAhead: stopped: " + ex); }
            }, "PZButter classReadAhead");
            t.setPriority(4);
            t.start();
        } catch (Throwable t) { Log.say("modClassReadAhead: not started: " + t); }
    }
}

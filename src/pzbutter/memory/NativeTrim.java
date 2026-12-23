package pzbutter;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * nativeMemTrim (Linux): loading a world frees a lot of memory outside the Java heap, but the C library keeps it. Once at the main menu
 * and once some seconds after a world started it is handed back ({@code malloc_trim}), on its own thread. Driven by {@link MemoryCare}.
 */
final class NativeTrim {
    private NativeTrim() {}

    static final Guard guard = new Guard("nativeMemTrim");
    /** After gcForced's collection (3 s), so what that one frees goes back too. */
    static final long WORLD_DELAY_MS = 8_000;

    private static boolean menuDone, worldDue;
    private static long worldMs;

    @Guarded("guard")
    static void init() { guard.arm(); }

    static void worldStart(long nowMs) { worldDue = true; worldMs = nowMs; }

    static void worldExit() { worldDue = menuDone = false; worldMs = 0; }

    /** The reason to trim now, or null. Once a second, game thread. */
    static String due(long nowMs) {
        if (worldDue && nowMs - worldMs >= WORLD_DELAY_MS) { worldDue = false; return "world loaded"; }
        if (!menuDone && worldMs == 0) { menuDone = true; return "main menu"; }
        return null;
    }

    @Guarded(value = "guard", check = true)
    static void poll(long nowMs) {
        String why = due(nowMs);
        if (why == null) return;
        Threads.daemon(() -> {
            try {
                long before = rssMb(), start = System.nanoTime();
                int r = trim();
                Log.say("nativeMemTrim (" + why + "): " + (r < 0 ? "not available" : "resident " + before + " -> " + rssMb() + " MB in " + (System.nanoTime() - start) / 1_000_000 + " ms"));
            } catch (Throwable t) { guard.fail(t); }
        }, "PZ Butter memory trim").start();
    }

    /** 1 = memory released, 0 = nothing to release, -1 = not available (another system or C library). */
    static int trim() {
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux")) return -1;
        try {
            Linker l = Linker.nativeLinker();
            var f = l.defaultLookup().find("malloc_trim");
            if (f.isEmpty()) return -1;
            return (int) l.downcallHandle(f.get(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG)).invokeExact(0L);
        } catch (Throwable t) { return -1; }
    }

    static long rssMb() {
        try {
            for (String s : Files.readAllLines(Path.of("/proc/self/status")))
                if (s.startsWith("VmRSS:")) return Long.parseLong(s.replaceAll("\\D", "")) / 1024;
        } catch (Exception e) { /* no such file here */ }
        return -1;
    }

    static void resetForTest() { worldExit(); }
}

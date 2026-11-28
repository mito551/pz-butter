package pzbutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * jitMode (inspired by PZO): once per process at world start. c1play: one compiler directive that excludes every method from C2
 * (code C2 compiled during loading stays). c2idle: the C2 compiler threads get the idle scheduling class (Linux only; a Proton run is a
 * Windows JVM and logs "inert"), rescanned for {@link #RESCANS} x 30 s so C2 threads the JVM starts later are caught too. auto: c1play on at most {@link #AUTO_CORES} logical cores. Any failure leaves the JIT as it is.
 */
public final class JitGovernor {
    private JitGovernor() {}

    static final int AUTO_CORES = 4;
    static final String DIRECTIVE = "[ { match: \"*.*\", c2: { Exclude: true } } ]";
    private static volatile boolean applied;

    static final int RESCANS = 20;
    static final long RESCAN_MS = 30_000;

    interface Act { void go() throws Throwable; }

    /** The mode cannot work on this JVM; logged as "inert", not as a failure. */
    static final class Inert extends Exception { Inert(String m) { super(m, null, false, false); } }

    /** "c1play", "c2idle" or "tiered" for a configured mode and a core count. */
    static String wanted(String mode, int cpus) {
        String m = mode == null ? "tiered" : mode.trim().toLowerCase(Locale.ROOT);
        return switch (m) {
            case "c1play" -> "c1play";
            case "c2idle" -> "c2idle";
            case "auto" -> cpus <= AUTO_CORES ? "c1play" : "tiered";
            default -> "tiered";
        };
    }

    /** Applies once; true when something was applied. directive/idle do the work (the real ones talk to the JVM). */
    static boolean apply(String mode, int cpus, Act directive, Act idle) {
        if (applied) return false;
        applied = true;
        String w = wanted(mode, cpus);
        try {
            switch (w) {
                case "c1play" -> directive.go();
                case "c2idle" -> idle.go();
                default -> { return false; }
            }
            Log.say("jitMode: " + w + " applied");
            return true;
        } catch (Inert i) {
            Log.say("jitMode: " + w + " inert (" + i.getMessage() + ")");
            return false;
        } catch (Throwable t) {
            Log.say("jitMode: " + w + " failed, JIT left as is: " + t);
            return false;
        }
    }

    static void resetForTest() { applied = false; }

    /** GameLoadingState.exit: the world starts. */
    public static void onWorldStart() {
        try {
            String mode = Settings.text("jitMode", "tiered");
            if (mode.equalsIgnoreCase("tiered")) return;
            apply(mode, Runtime.getRuntime().availableProcessors(), JitGovernor::addDirective, JitGovernor::idleC2);
        } catch (Throwable t) { Log.say("jitMode: " + t); }
    }

    private static void addDirective() throws Exception {
        Path f = Files.createTempFile("pzbutter-c2off", ".json");
        try {
            Files.writeString(f, DIRECTIVE);
            javax.management.MBeanServer s = java.lang.management.ManagementFactory.getPlatformMBeanServer();
            s.invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "compilerDirectivesAdd",
                new Object[] {new String[] {f.toString()}}, new String[] {String[].class.getName()});
        } finally { Files.deleteIfExists(f); }
    }

    /** Thread ids under a /proc task directory whose comm starts with "C2 CompilerThre". */
    static List<Integer> c2Threads(Path taskDir) throws IOException {
        List<Integer> out = new ArrayList<>();
        try (var ds = Files.newDirectoryStream(taskDir)) {
            for (Path t : ds) {
                try {
                    if (Files.readString(t.resolve("comm")).startsWith("C2 CompilerThre")) out.add(Integer.parseInt(t.getFileName().toString()));
                } catch (IOException | NumberFormatException skip) { }
            }
        }
        return out;
    }

    static void checkLinux(String osName) throws Inert {
        if (!osName.toLowerCase(Locale.ROOT).contains("linux")) throw new Inert("not a Linux JVM");
    }

    /** Sets every C2 thread under taskDir not in done; a thread is tried once. Returns how many setIdle accepted. */
    static int idleNew(Path taskDir, Set<Integer> done, IntPredicate setIdle) throws IOException {
        int n = 0;
        for (int tid : c2Threads(taskDir)) if (done.add(tid) && setIdle.test(tid)) n++;
        return n;
    }

    private static void idleC2() throws Throwable {
        checkLinux(System.getProperty("os.name", ""));
        var linker = java.lang.foreign.Linker.nativeLinker();
        var h = linker.downcallHandle(linker.defaultLookup().find("sched_setscheduler").orElseThrow(),
            java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_INT, java.lang.foreign.ValueLayout.JAVA_INT,
                java.lang.foreign.ValueLayout.JAVA_INT, java.lang.foreign.ValueLayout.ADDRESS));
        // sched_param: priority 0 (SCHED_IDLE ignores it); global arena, the rescan thread uses it after this returns
        var param = java.lang.foreign.Arena.global().allocate(java.lang.foreign.ValueLayout.JAVA_INT);
        IntPredicate setIdle = tid -> {
            try {
                if ((int) h.invokeExact(tid, 5, param) == 0) return true;
            } catch (Throwable t) { /* logged below */ }
            Log.say("jitMode: c2idle failed for tid " + tid);
            return false;
        };
        Path tasks = Path.of("/proc/self/task");
        Set<Integer> done = new java.util.HashSet<>();
        Log.say("jitMode: c2idle set " + idleNew(tasks, done, setIdle) + " C2 threads");
        // ponytail: rescans stop after 10 minutes; a C2 thread the JVM starts later keeps normal priority
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < RESCANS; i++) {
                    Thread.sleep(RESCAN_MS);
                    int n = idleNew(tasks, done, setIdle);
                    if (n > 0) Log.say("jitMode: c2idle set " + n + " late C2 threads");
                }
            } catch (Throwable e) { Log.say("jitMode: c2idle rescan: " + e); }
        }, "PZButter-c2idle");
        t.setDaemon(true);
        t.start();
    }
}

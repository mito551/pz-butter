package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * aotTwoStep: the recording launch only writes client.aot.config at exit; a second small JVM builds client.aot from it once the game has
 * let go of its heap (-XX:AOTMode=create). One-step AOTCacheOutput starts that JVM while the game still runs and passes it every
 * argument through JAVA_TOOL_OPTIONS, which Windows caps at 32,767 characters. The helper is this class's main, run from PZButter.jar,
 * so it must touch nothing but the JDK.
 */
final class AotAssemble {
    private AotAssemble() {}

    static final String CONFIG = "client.aot.config", CACHE = "client.aot", ARGS = "aot-create.args";
    /** A claimed config older than this belongs to an assembly that was killed. */
    private static final long STALE_MS = 10 * 60_000L;

    private static String quote(String a) { return '"' + a.replace("\\", "\\\\").replace("\"", "\\\"") + '"'; }

    private static final java.util.Set<String> SHAPE_BOOL_FLAGS = java.util.Set.of(
        "UseG1GC", "UseZGC", "UseParallelGC", "UseSerialGC", "ZGenerational",
        "UseCompactObjectHeaders", "UseCompressedOops", "UseCompressedClassPointers", "AOTClassLinking",
        "UseTypeSpeculation", "CompactStrings");   // jitSteady's -UseTypeSpeculation sets TypeProfileLevel to 0, and the JVM compares that

    /**
     * The flags that shape the archive: the collector, the object layout, the profile layout and the module graph. Agents, logs and JFR stay
     * out. A flag that the JVM compares and that is missing here makes it refuse the recording ("setting (0) does not equal the current ...").
     */
    static boolean shapes(String a) {
        if (a.startsWith("-XX:")) {
            if (a.length() < 6) return false;
            char sign = a.charAt(4);
            if (sign == '+' || sign == '-') {
                if (a.equals("-XX:+UnlockExperimentalVMOptions") || a.equals("-XX:+UnlockDiagnosticVMOptions")) return true;
                return SHAPE_BOOL_FLAGS.contains(a.substring(5));
            }
            return a.startsWith("-XX:G1HeapRegionSize=") || a.startsWith("-XX:TypeProfile") || a.startsWith("-XX:ObjectAlignmentInBytes=");
        }
        return a.startsWith("--add-") || a.startsWith("--enable-native-access");
    }

    /** The @argfile of the create run (no command-line limit). The cache is written to .tmp, so a half-written one is never mapped. */
    static Path writeCreateArgs(Path dir, Path config, Path cache, List<String> jvmArgs, String cp) throws java.io.IOException {
        List<String> a = new ArrayList<>();
        a.add("-Djava.class.path=" + cp);
        for (String f : jvmArgs) if (shapes(f)) a.add(f);
        // an agent and a flight recording each added their module to the recording, and the JVM compares that list
        if (jvmArgs.stream().anyMatch(f -> f.startsWith("-javaagent:"))) a.add("--add-modules=java.instrument");
        if (jvmArgs.stream().anyMatch(f -> f.startsWith("-XX:StartFlightRecording"))) a.add("--add-modules=jdk.jfr");
        // JDK 25 with class linking: a lambda whose nest host was redefined while recording leaves a hole in the cache, and every start with it crashes
        a.add("-XX:+UnlockDiagnosticVMOptions");
        a.add("-XX:-AOTInvokeDynamicLinking");
        a.add("-Xmx1024m");
        a.add("-XX:AOTMode=create");
        a.add("-XX:AOTConfiguration=" + config);
        a.add("-XX:AOTCache=" + cache + ".tmp");
        a.add("-Xlog:aot=info:file=" + cache + ".create.log");
        Path out = dir.resolve(ARGS);
        Files.write(out, a.stream().map(AotAssemble::quote).toList());
        return out;
    }

    private static Path busy(Path dir) { return dir.resolve(CONFIG + ".busy"); }

    /** A recording waits to be built, or is being built now. */
    static boolean pending(Path dir) {
        try {
            if (Files.isRegularFile(dir.resolve(CONFIG)) && Files.isRegularFile(dir.resolve(ARGS))) return true;
            return Files.isRegularFile(busy(dir)) && System.currentTimeMillis() - Files.getLastModifiedTime(busy(dir)).toMillis() < STALE_MS;
        } catch (java.io.IOException e) { return false; }
    }

    /** Test seam: runs the create JVM, returns its exit code. */
    interface Runner { int run(Path dir) throws Exception; }

    /** Builds the cache, then starts a JVM with it once: a cache can kill the JVM before any code of ours runs, and then the game would never start again. */
    static int create(Path dir) throws Exception {
        int rc = java(dir, ARGS, "aot-create.out");
        if (rc != 0) return rc;
        List<String> trial = new ArrayList<>(Files.readAllLines(dir.resolve(ARGS)));
        trial.removeIf(l -> l.startsWith("\"-Xlog") || l.contains("AOT") && !l.startsWith("\"-XX:AOTCache="));   // the game starts with the cache alone
        for (String a : List.of("-XX:-CreateCoredumpOnCrash", "-XX:ErrorFile=" + dir.resolve("aot-trial.err"), "-version")) trial.add(quote(a));
        Files.write(dir.resolve("aot-trial.args"), trial);
        return java(dir, "aot-trial.args", "aot-trial.out");
    }

    private static int java(Path dir, String args, String out) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
        Process p = new ProcessBuilder(java.toString(), "@" + dir.resolve(args)).redirectErrorStream(true)
            .redirectOutput(dir.resolve(out).toFile()).start();
        if (p.waitFor(5, TimeUnit.MINUTES)) return p.exitValue();
        p.destroyForcibly();
        return -1;
    }

    /** One attempt per recording: the rename claims the config, so a second helper finds none; success or not, it is used up. */
    static void assemble(Path dir, Runner runner) throws Exception {
        try { Files.move(dir.resolve(CONFIG), busy(dir), StandardCopyOption.ATOMIC_MOVE); }
        catch (java.io.IOException e) { return; }
        Files.setLastModifiedTime(busy(dir), java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        Path tmp = dir.resolve(CACHE + ".tmp");
        try {
            int rc = runner.run(dir);
            if (rc == 0 && Files.isRegularFile(tmp)) Files.move(tmp, dir.resolve(CACHE), StandardCopyOption.REPLACE_EXISTING);
            else System.out.println("aot assembly failed, exit " + rc);
        } finally {
            Files.deleteIfExists(tmp);
            Files.deleteIfExists(busy(dir));
        }
    }

    /** Starts the helper: it waits for waitPid to end (0: at once), then assembles. */
    static void spawn(Path dir, long waitPid) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
        Path self = Path.of(AotAssemble.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        new ProcessBuilder(java.toString(), "-Xmx32m", "-cp", self.toString(), "pzbutter.AotAssemble", Long.toString(waitPid), dir.toString())
            .redirectErrorStream(true).redirectOutput(dir.resolve("aot-helper.out").toFile()).start();
    }

    public static void main(String[] args) throws Exception {
        long pid = Long.parseLong(args[0]);
        if (pid > 0) {
            var parent = ProcessHandle.of(pid);
            if (parent.isPresent()) parent.get().onExit().get(2, TimeUnit.MINUTES);
        }
        assemble(Path.of(args[1]), AotAssemble::create);
    }

    private static boolean armed, spawned;

    /** In a recording JVM: at exit, write the create args from this JVM's own flags and start the waiting helper. */
    static synchronized void armOnExit(Path dir) {
        if (armed) return;
        armed = true;
        Threads.onExit(() -> {
            try {
                writeCreateArgs(dir, busy(dir), dir.resolve(CACHE), java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments(),
                    System.getProperty("java.class.path"));
                spawn(dir, ProcessHandle.current().pid());
            } catch (Throwable t) { Log.say("aotCache: assembly not started: " + t); }
        }, "PZButter-aotAssemble");
    }

    /** A recording whose helper never ran (reboot, killed): build it now, once per launch. */
    static synchronized void assembleIfPending(Path dir) {
        if (spawned || !Files.isRegularFile(dir.resolve(CONFIG))) return;
        spawned = true;
        try { spawn(dir, 0); } catch (Throwable t) { Log.say("aotCache: assembly not started: " + t); }
    }
}

package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * The launcher-JSON edits of gcMode, gcG1Tuned, gcPauseMs, jitSteady and aotCache (inspired by PZO), all for {@link JvmJson}.
 * They act on the next launch. Each returns an undo-only edit (no adds) while its key is off.
 */
final class JvmFlags {
    private JvmFlags() {}

    private static String name(String a) {
        if (!a.startsWith("-XX:")) return a;
        String b = a.substring(4);
        if (b.startsWith("+") || b.startsWith("-")) b = b.substring(1);
        int eq = b.indexOf('=');
        return eq < 0 ? b : b.substring(0, eq);
    }

    // ---- gcMode ----

    static boolean zgc(String a) { return a.contains("ZGC") || a.contains("ZGenerational"); }

    /** stock never switches; g1 always; auto at most gcG1Cores logical cores. */
    static boolean wantG1(String mode, int cpus, int g1Cores) {
        String m = mode == null ? "stock" : mode.trim().toLowerCase(Locale.ROOT);
        return m.equals("g1") || (m.equals("auto") && cpus <= g1Cores);
    }

    static final List<String> TUNED = List.of("-XX:G1NewSizePercent=2", "-XX:G1MaxNewSizePercent=4", "-XX:MaxTenuringThreshold=0", "-XX:-G1UseAdaptiveIHOP",
        "-XX:InitiatingHeapOccupancyPercent=70", "-XX:G1MixedGCCountTarget=24", "-XX:G1MixedGCLiveThresholdPercent=50", "-XX:G1HeapWastePercent=10",
        "-XX:ReservedCodeCacheSize=512m", "-XX:SweeperThreshold=50");
    private static final List<String> EXPERIMENTAL = List.of("G1NewSizePercent", "G1MaxNewSizePercent");

    /**
     * The tuned set: only on Java 25, only flags the running JVM knows (an unknown -XX flag stops the JVM before any code runs), the
     * pause target first (5 ms when pauseMs is 0 and the plain switch is not adding it). Empty when the release differs.
     */
    static List<String> tunedSet(int javaRelease, Predicate<String> known, int pauseMs) {
        if (javaRelease != 25) return List.of();
        List<String> out = new ArrayList<>();
        boolean experimental = false;
        if (pauseMs == 0) out.add("-XX:MaxGCPauseMillis=5");
        for (String f : TUNED) {
            if (!known.test(name(f))) continue;
            if (EXPERIMENTAL.contains(name(f))) experimental = true;
            out.add(f);
        }
        if (experimental) out.add(0, "-XX:+UnlockExperimentalVMOptions");
        out.add(0, "-XX:+IgnoreUnrecognizedVMOptions");
        return out;
    }

    static boolean knownFlag(String flag) {
        try {
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
            bean.getVMOption(flag);
            return true;
        } catch (Throwable t) { return false; }
    }

    static List<JvmJson.Edit> gcEdits(String mode, int cpus, int g1Cores, boolean tuned, int pauseMs, int javaRelease, Predicate<String> known) {
        if (!wantG1(mode, cpus, g1Cores)) return List.of(new JvmJson.Edit("gc", List.of(), a -> false), new JvmJson.Edit("gctune", List.of(), a -> false));
        List<String> add = new ArrayList<>(List.of("-XX:+UseG1GC"));
        String pause = pauseMs > 0 ? "-XX:MaxGCPauseMillis=" + pauseMs : null;
        if (pause != null) add.add(pause);
        JvmJson.Edit plain = new JvmJson.Edit("gc", add, a -> pause != null && name(a).equals("MaxGCPauseMillis"), JvmFlags::zgc, JvmFlags::zgc);
        List<String> t = tuned ? tunedSet(javaRelease, known, pauseMs) : List.of();
        List<String> names = new ArrayList<>();
        for (String f : TUNED) names.add(name(f));
        names.add("MaxGCPauseMillis");
        JvmJson.Edit tune = t.isEmpty() ? new JvmJson.Edit("gctune", List.of(), a -> false)
            : new JvmJson.Edit("gctune", t, a -> !a.equals(pause) && names.contains(name(a)), a -> a.startsWith("-Dpzbutter.gc="), null);   // only arrays the plain switch edited
        return List.of(plain, tune);
    }

    // ---- jitSteady ----

    static final List<String> STEADY = List.of("-XX:PerMethodTrapLimit=0", "-XX:PerBytecodeTrapLimit=0", "-XX:-UseTypeSpeculation");

    static JvmJson.Edit jitSteady(boolean on) {
        List<String> names = STEADY.stream().map(JvmFlags::name).toList();
        return new JvmJson.Edit("jit", on ? STEADY : List.of(), a -> names.contains(name(a)));
    }

    // ---- aotCache ----

    enum Aot { LOOSE, RECORD, USE }

    /**
     * The next launch's form. running is what this JVM was started with (the -Dpzbutter.aot marker), cacheOk: the cache file exists and its
     * recorded fingerprint equals the installed files'. A foreign AOT flag, a harness run or the key off means loose.
     */
    static Aot nextAot(boolean on, boolean foreign, boolean harness, Aot running, boolean cacheOk) {
        if (!on || foreign || harness) return Aot.LOOSE;
        if (running == Aot.RECORD) return Aot.USE;   // this launch writes the cache when it exits; a missing file sends the next USE launch back to RECORD
        return cacheOk ? Aot.USE : Aot.RECORD;
    }

    static boolean aotFlag(String a) {
        return a.startsWith("-XX:AOT") || a.startsWith("-XX:+AOT") || a.startsWith("-XX:-AOT") || a.startsWith("-XX:SharedArchiveFile") || a.startsWith("-XX:ArchiveClassesAtExit");
    }

    /** What the launcher json already holds is ours only when the marker is there. */
    static boolean foreignAot(String json) {
        if (json == null || json.contains("-Dpzbutter.aot=")) return false;
        for (String s : json.split("\"")) if (aotFlag(s) && !s.startsWith("-XX:-AOTClassLinking") || s.startsWith("-Dpzoptpreloader.aot")) return true;
        return false;
    }

    static String fingerprint(Path... files) {
        StringBuilder b = new StringBuilder(Runtime.version().toString());
        for (Path f : files) {
            try { b.append('|').append(f.getFileName()).append(':').append(Files.size(f)).append(':').append(Files.getLastModifiedTime(f).toMillis()); }
            catch (Exception ex) { b.append("|?"); }
        }
        return b.toString();
    }

    static JvmJson.Edit aotEdit(Aot next, Path cache, boolean noIndy) {
        if (next == Aot.LOOSE) return new JvmJson.Edit("aot", List.of(), a -> false);
        List<String> add = new ArrayList<>();
        add.add(next == Aot.RECORD ? "-XX:AOTCacheOutput=" + cache : "-XX:AOTCache=" + cache);
        if (noIndy && next == Aot.RECORD) add.add("-XX:-AOTClassLinking");
        return new JvmJson.Edit("aot", add, JvmFlags::aotFlag);
    }

    // ---- all of them ----

    /** The feature edits for this launch (JvmJson runs them after the heap edit). Keys off: undo-only edits. */
    static List<JvmJson.Edit> all(String json, Path aotDir, Path... installed) {
        List<JvmJson.Edit> out = new ArrayList<>();
        out.addAll(gcEdits(Settings.text("gcMode", "stock"), Runtime.getRuntime().availableProcessors(), Settings.num("gcG1Cores", 4, 1, 256),
            Settings.flag("gcG1Tuned"), Settings.num("gcPauseMs", 0, 0, 1000), Runtime.version().feature(), JvmFlags::knownFlag));
        out.add(jitSteady(Settings.flag("jitSteady")));
        boolean on = Settings.flag("aotCache");
        Path cache = aotDir.resolve("client.aot"), state = cache.resolveSibling("client.aot.state");
        Aot running = Aot.LOOSE;
        for (String a : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (a.startsWith("-XX:AOTCacheOutput=")) running = Aot.RECORD;
            else if (a.startsWith("-XX:AOTCache=") && running == Aot.LOOSE) running = Aot.USE;
        }
        try {
            String fp = fingerprint(installed);
            Files.createDirectories(cache.getParent());
            if (on && running == Aot.RECORD) Files.writeString(state, fp);   // the cache this launch writes belongs to these files
            boolean ok = Files.isRegularFile(cache) && Files.isRegularFile(state) && Files.readString(state).equals(fp);
            if (on && !ok) Files.deleteIfExists(cache);
            out.add(aotEdit(nextAot(on, foreignAot(json), System.getProperty("pzbutter.harness") != null, running, ok), cache, Settings.flag("aotNoIndy")));
        } catch (Exception ex) {
            Log.say("aotCache: left alone: " + ex);
            out.add(new JvmJson.Edit("aot", List.of(), a -> false));
        }
        return out;
    }
}

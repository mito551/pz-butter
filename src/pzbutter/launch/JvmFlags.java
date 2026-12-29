package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
        "-XX:G1PeriodicGCInterval=30000", "-XX:ReservedCodeCacheSize=512m", "-XX:SweeperThreshold=50");
    private static final List<String> EXPERIMENTAL = List.of("G1NewSizePercent", "G1MaxNewSizePercent", "G1MixedGCLiveThresholdPercent");   // {experimental} in Java 25's PrintFlagsFinal

    /**
     * The tuned set: only on Java 25, only flags the running JVM knows (an unknown -XX flag stops the JVM before any code runs), the
     * pause target first (5 ms when pauseMs is 0 and the plain switch is not adding it). Empty when the release differs.
     */
    static List<String> tunedSet(int javaRelease, Predicate<String> known, int pauseMs) {
        if (javaRelease != 25) return List.of();
        List<String> out = new ArrayList<>();
        boolean experimental = false;
        if (pauseMs == 0) out.add("-XX:MaxGCPauseMillis=12");
        for (String f : TUNED) {
            if (!known.test(name(f)) && !EXPERIMENTAL.contains(name(f))) continue;   // a locked experimental flag is invisible to the diagnostic bean; Java 25 has both
            if (EXPERIMENTAL.contains(name(f))) experimental = true;
            out.add(f);
        }
        if (experimental) out.add(0, "-XX:+UnlockExperimentalVMOptions");
        out.add(0, "-XX:+IgnoreUnrecognizedVMOptions");
        return out;
    }

    private static final com.sun.management.HotSpotDiagnosticMXBean DIAG_BEAN = diagBean();
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> KNOWN_FLAGS = new java.util.concurrent.ConcurrentHashMap<>(32);

    private static com.sun.management.HotSpotDiagnosticMXBean diagBean() {
        try { return java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class); }
        catch (Throwable t) { return null; }
    }

    static boolean knownFlag(String flag) {
        Boolean cached = KNOWN_FLAGS.get(flag);
        if (cached != null) return cached;
        boolean ok = false;
        try {
            if (DIAG_BEAN != null) {
                DIAG_BEAN.getVMOption(flag);
                ok = true;
            }
        } catch (Throwable t) { ok = false; }
        KNOWN_FLAGS.put(flag, ok);
        return ok;
    }

    static List<JvmJson.Edit> gcEdits(String mode, int cpus, int g1Cores, boolean tuned, int pauseMs, int javaRelease, Predicate<String> known) {
        JvmJson.Edit none = new JvmJson.Edit("gc", List.of(), a -> false), none2 = new JvmJson.Edit("gcpause", List.of(), a -> false), none3 = new JvmJson.Edit("gctune", List.of(), a -> false);
        if (!wantG1(mode, cpus, g1Cores)) return List.of(none, none2, none3);
        // the switch: only arrays that select ZGC (the stock Windows arrays already hold G1)
        JvmJson.Edit plain = new JvmJson.Edit("gc", List.of("-XX:+UseG1GC"), a -> false, JvmFlags::zgc, JvmFlags::zgc);
        boolean g1 = true;
        Predicate<String> hasG1 = a -> a.equals("-XX:+UseG1GC") || a.startsWith("-Dpzbutter.gc=");
        String pause = pauseMs > 0 ? "-XX:MaxGCPauseMillis=" + pauseMs : null;
        JvmJson.Edit pe = pause == null ? none2 : new JvmJson.Edit("gcpause", List.of(pause), a -> name(a).equals("MaxGCPauseMillis"), hasG1, null);
        List<String> t = tuned ? tunedSet(javaRelease, known, pauseMs) : List.of();
        List<String> names = new ArrayList<>();
        for (String f : TUNED) names.add(name(f));
        names.add("MaxGCPauseMillis");
        JvmJson.Edit tune = t.isEmpty() ? none3
            : new JvmJson.Edit("gctune", t, a -> !a.equals(pause) && !a.startsWith("-Dpzbutter.gcpause=") && names.contains(name(a)), hasG1, null);   // a player's own tuning of one of these wins
        return List.of(plain, pe, tune);
    }

    // ---- jitSteady ----

    static final List<String> STEADY = List.of("-XX:PerMethodTrapLimit=0", "-XX:PerBytecodeTrapLimit=0", "-XX:-UseTypeSpeculation");

    static JvmJson.Edit jitSteady(boolean on) {
        List<String> names = STEADY.stream().map(JvmFlags::name).toList();
        return new JvmJson.Edit("jit", on ? STEADY : List.of(), a -> names.contains(name(a)));
    }

    /** Any System.gc (a mod's collectgarbage, gcForced) starts a concurrent cycle instead of a stop-the-world full collection. */
    static JvmJson.Edit explicitGc(boolean on, Predicate<String> known) {
        boolean add = on && known.test("ExplicitGCInvokesConcurrent");
        return new JvmJson.Edit("explicitgc", add ? List.of("-XX:+ExplicitGCInvokesConcurrent") : List.of(),
            a -> a.contains("ExplicitGCInvokesConcurrent") || a.endsWith("DisableExplicitGC"));
    }

    /** One launch records an AOT cache: one-step (AOTCacheOutput) or the record step of two-step (AOTMode=record). */
    public static boolean isAotRecording(List<String> jvmArgs) {
        return jvmArgs.stream().anyMatch(a -> a.startsWith("-XX:AOTCacheOutput=") || a.equals("-XX:AOTMode=record"));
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

    /**
     * fileOk: the cache file and its fingerprint are there. A use launch whose JVM runs without sharing rejected the cache (another
     * classpath, a JVM update): not good. used null = cannot tell, trust the file.
     */
    static boolean cacheGood(boolean fileOk, Aot running, Boolean used) {
        return fileOk && !(running == Aot.USE && Boolean.FALSE.equals(used));
    }

    /** Whether this JVM maps a CDS/AOT archive (jdk.internal.misc, exported by the stock launcher flags); null when it cannot be read. */
    static Boolean sharingOn() {
        try { return (Boolean) Class.forName("jdk.internal.misc.CDS").getMethod("isUsingArchive").invoke(null); }
        catch (Throwable t) { return null; }
    }

    static boolean aotFlag(String a) {
        return a.startsWith("-XX:AOT") || a.startsWith("-XX:+AOT") || a.startsWith("-XX:-AOT") || a.startsWith("-XX:SharedArchiveFile") || a.startsWith("-XX:ArchiveClassesAtExit") || a.startsWith("-Xlog:aot=info:file=");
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

    /** cp: the jar-only classpath that replaces the launcher's (the JVM takes the last -Djava.class.path). */
    static JvmJson.Edit aotEdit(Aot next, Path cache, boolean noIndy, String cp) { return aotEdit(next, cache, noIndy, cp, false); }

    static JvmJson.Edit aotEdit(Aot next, Path cache, boolean noIndy, String cp, boolean twoStep) {
        if (next == Aot.LOOSE) return new JvmJson.Edit("aot", List.of(), a -> false);
        List<String> add = new ArrayList<>();
        add.add("-Djava.class.path=" + cp);
        if (next == Aot.USE) add.add("-XX:AOTCache=" + cache);
        else if (twoStep) { add.add("-XX:AOTMode=record"); add.add("-XX:AOTConfiguration=" + cache + ".config"); }
        else add.add("-XX:AOTCacheOutput=" + cache);
        if (noIndy && next == Aot.RECORD) add.add("-XX:-AOTClassLinking");
        // why an assembly fails (stdout of the game is empty under Proton). %p: two JVMs on one log name cannot rotate it on Windows
        if (next == Aot.RECORD) add.add("-Xlog:aot=info:file=" + cache + (twoStep ? ".record" : "") + ".%p.log");
        return new JvmJson.Edit("aot", add, a -> aotFlag(a) || a.startsWith("-Djava.class.path="));
    }

    // ---- all of them ----

    /** Paths the aot step needs; null members mean it cannot run (then it only undoes). installed[0] is the game jar (its folder is the game's). */
    record AotPaths(Path dir, Path... installed) {}

    /**
     * The launcher classpath without the stock "." (a directory makes the JVM refuse to create an AOT cache and stop), joined for a
     * -Djava.class.path override; null when nothing or another directory is left.
     */
    static String aotClasspath(String json) {
        List<String> cp = new ArrayList<>(classpath(json));
        cp.remove(".");
        if (cp.isEmpty()) return null;
        for (String v : cp) if (!v.endsWith(".jar")) return null;
        return String.join(java.io.File.pathSeparator, cp);
    }

    private static final Set<String> GAME_DATA = Set.of("media", "mods", "Workshop", "jre", "jre64", "natives", "launcher", "license", "steamapps");

    /** True when the game folder holds class files outside its data folders: something loads code through ".", which the override drops. */
    static boolean looseClasses(Path game) throws java.io.IOException {
        java.io.File root = game.toFile();
        java.io.File[] top = root.listFiles();
        if (top == null) return false;
        var stack = new java.util.ArrayDeque<java.io.File>();
        var depths = new java.util.ArrayDeque<Integer>();
        for (java.io.File f : top) {
            String n = f.getName();
            if (f.isDirectory()) {
                if (!GAME_DATA.contains(n)) { stack.push(f); depths.push(1); }
            } else if (n.endsWith(".class")) {
                return true;
            }
        }
        while (!stack.isEmpty()) {
            java.io.File dir = stack.pop();
            int depth = depths.pop();
            if (depth >= 12) continue;
            java.io.File[] kids = dir.listFiles();
            if (kids == null) continue;
            for (java.io.File f : kids) {
                if (f.isDirectory()) {
                    stack.push(f);
                    depths.push(depth + 1);
                } else if (f.getName().endsWith(".class")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The launcher json's classpath entries (empty when absent). */
    static List<String> classpath(String json) {
        List<String> out = new ArrayList<>();
        if (json == null) return out;
        int k = json.indexOf("\"classpath\"");
        if (k < 0) return out;
        int o = json.indexOf('[', k), c = o < 0 ? -1 : json.indexOf(']', o);
        if (c < 0) return out;
        for (String item : json.substring(o + 1, c).split(",")) {
            String v = item.trim().replace("\"", "");
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    private static JvmJson.Edit undo(String m) { return new JvmJson.Edit(m, List.of(), a -> false); }

    /** C-286: JDK 25 compact object headers (~10-15% smaller live heap). The concurrent explicit GC (C-282) is explicitGc's. */
    static JvmJson.Edit gcSafetyEdit(boolean on, int javaRelease, Predicate<String> known) {
        if (!on) return new JvmJson.Edit("gcsafe", List.of(), a -> false);
        List<String> flags = new ArrayList<>();
        if (javaRelease >= 25 && known.test("UseCompactObjectHeaders")) flags.add("-XX:+UseCompactObjectHeaders");
        return new JvmJson.Edit("gcsafe", flags, a -> name(a).equals("UseCompactObjectHeaders"));
    }

    /**
     * The feature edits for this launch (JvmJson runs them after the heap edit). A key off, jvmJson off or a failure gives an undo-only
     * edit, so nothing a later run wrote stays behind.
     */
    static List<JvmJson.Edit> all(String json, boolean jvmJson, AotPaths aot) {
        List<JvmJson.Edit> out = new ArrayList<>();
        try {
            out.addAll(gcEdits(Settings.mode("gcMode"), Runtime.getRuntime().availableProcessors(), 4,
                Settings.flag("gcG1Tuned"), Settings.num("gcPauseMs"), Runtime.version().feature(), JvmFlags::knownFlag));
        } catch (Throwable t) { Log.say("gcMode: " + t); out.addAll(List.of(undo("gc"), undo("gcpause"), undo("gctune"))); }
        try {
            out.add(gcSafetyEdit(jvmJson, Runtime.version().feature(), JvmFlags::knownFlag));
        } catch (Throwable t) { out.add(undo("gcsafe")); }
        boolean steady = Settings.flag("jitSteady") && Runtime.version().feature() >= 25;
        for (String f : STEADY) if (!knownFlag(name(f))) steady = false;
        out.add(jitSteady(steady));
        out.add(explicitGc(jvmJson, JvmFlags::knownFlag));
        JvmJson.Edit aotE = aot == null || !jvmJson ? undo("aot") : aotStep(json, aot);
        if (aotE.add().isEmpty() && aot != null && jvmJson && Settings.flag("wovenJar")) aotE = wovenOnlyStep(json, aot);   // no AOT launch: the woven jar still serves
        out.add(aotE);
        return out;
    }

    /** luajit.jar of this cache folder when both it and luajit.list exist, else null. */
    static Path luaJitJarFor(Path folder) { return LuaJitCache.usable(folder) ? LuaJitCache.jarOf(folder) : null; }

    /** The woven jar to put first on the class path, or null. Its unsigned classes need the unsigned game copy beside them, asked for or not. */
    static Path wovenFor(boolean wanted, Path aotDir) {
        return wanted ? WovenManifest.usableWithMods(aotDir.resolveSibling("woven")) : null;
    }

    /**
     * cp with the woven jar first, then the compiled-Lua cache (when separate), and non-merged accepted mod jars last.
     * When {@code woven} is a unified jar (already containing game-unsigned + merged mods), the game jar entry is replaced
     * in-place by {@code woven} and already-merged mod jars are omitted, collapsing ~80 classpath entries into one.
     */
    static String wovenClasspath(String cp, Path woven, List<Path> added) {
        String sep = java.io.File.pathSeparator;
        added.add(woven);
        WovenManifest.Manifest m = WovenManifest.manifestOf(woven);
        List<String> out = new ArrayList<>();
        out.add(woven.toString());
        if (m != null && m.unified()) {
            for (String e : WovenManifest.parseClasspath(cp, sep)) {
                String fn = Path.of(e).getFileName().toString();
                if (!fn.equals("projectzomboid.jar") && !fn.equals("game-unsigned.jar")) out.add(e);
            }
        } else {
            out.add(cp);
        }
        boolean luaInWoven = false;
        try {
            Path wl = woven.resolveSibling(WovenManifest.listName(woven.getFileName().toString()));
            luaInWoven = !WovenManifest.luaClasses(wl).isEmpty();
        } catch (Throwable ignored) { }
        Path jitJar = luaInWoven ? null : luaJitJarFor(LuaJitCache.folder());
        if (jitJar != null) {
            out.add(1, jitJar.toString());
            added.add(jitJar);
        }
        Path agent = m != null && m.luajitBaked() ? LuajitCoord.agentJarPath() : null;
        if (agent != null && Files.isRegularFile(agent) && !cp.contains(agent.toString())) {
            out.add(1, agent.toString());
            added.add(agent);
        }
        String all = String.join(sep, out);
        if (Settings.flag("wovenJarMods") || m != null && !m.modJars().isEmpty()) {   // C-309: a jar with mod classes in it needs the mod jars
            List<Path> mods = new ArrayList<>(ModJars.forLauncher(woven.getParent()));
            if (m != null) mods.removeAll(m.mergedJars().keySet());
            all = ModJars.appendTo(all, mods, sep);
            added.addAll(mods);
        }
        return all;
    }

    /**
     * cp with ZombieBuddy's jar last, where its agent puts it. The JVM runs no agents while it builds the cache, so without this the mods'
     * classes in the woven jar miss ByteBuddy there, and one missing class ends the build.
     */
    static String withZombieBuddy(String cp, Path zb, List<Path> added) {
        String sep = java.io.File.pathSeparator;
        for (String e : WovenManifest.parseClasspath(cp, sep)) if (Path.of(e).getFileName().equals(zb.getFileName())) return cp;
        added.add(zb);
        return cp + sep + zb;
    }

    /**
     * C-502: cp with the game's own jar last. The saved copies before it are in the Zomboid folder: once a player deletes that, the JVM skips
     * the missing entries and the game starts from this one. A cache recorded without the extra entry stays valid (its class path is a prefix).
     */
    static String withGame(String cp, Path game) {
        String sep = java.io.File.pathSeparator, name = game.getFileName().toString();
        return WovenManifest.parseClasspath(cp, sep).contains(name) ? cp : cp + sep + name;
    }

    /**
     * cp with what a linked cache depends on: every jar the saved jar was made from (the JVM refuses the cache when one changed or is
     * gone) and the stamp PZ Butter takes away when anything else did. Text files the game rewrites stay out; the stamp covers them.
     */
    static String watched(String cp, WovenManifest.Manifest m, Path stamp) {
        if (m == null) return cp;
        String sep = java.io.File.pathSeparator;
        var have = new java.util.HashSet<>(WovenManifest.parseClasspath(cp, sep));
        var out = new StringBuilder(cp);
        for (var jars : List.of(m.inputs().keySet(), m.mergedJars().keySet(), m.modJars().keySet()))
            for (Path p : jars)
                if (p.toString().endsWith(".jar") && !have.contains(p.getFileName().toString()) && have.add(p.toString())) out.append(sep).append(p);
        return out.append(sep).append(stamp).toString();
    }

    /** C-521: the saved jar stays on the class path after an unsubscribe; this agent in the game folder takes it off again. */
    private static void addGuard(List<String> flags, AotPaths aot) {
        if (aot.installed().length < 2) return;   // our own jar is not known
        try { flags.add(WovenGuard.install(aot.installed()[0].toAbsolutePath().getParent(), aot.installed()[1], aot.dir().toAbsolutePath().getParent())); }
        catch (Throwable t) { Log.say("wovenJar: no guard, turn wovenJar off before removing PZ Butter: " + t); }
    }

    /**
     * wovenJar without the AOT cache: only the class path changes (the unsigned game copy or unified jar, the Lua cache,
     * and non-merged mod jars), no AOT flag. An undo-only edit when there is no usable jar yet: that launch saves one.
     */
    private static JvmJson.Edit wovenOnlyStep(String json, AotPaths aot) {
        try {
            Path woven = WovenManifest.usableWithMods(aot.dir().resolveSibling("woven"));
            if (woven == null) return undo("aot");
            String cp = aotClasspath(json);
            if (cp == null) { Log.say("wovenJar: the launcher leaves it out, the classpath holds a directory besides '.'"); return undo("aot"); }
            if (looseClasses(aot.installed()[0].getParent())) { Log.say("wovenJar: the launcher leaves it out, the game folder holds loose class files"); return undo("aot"); }
            Path game = aot.installed()[0];
            if (!WovenManifest.isUnified(woven)) {
                Path copy = aot.dir().resolve("game-unsigned.jar");
                if (!UnsignedJar.usable(game, copy, System.getProperty("java.class.path"))) return undo("aot");
                cp = UnsignedJar.swap(cp, game.getFileName().toString(), copy);
            }
            cp = withGame(wovenClasspath(cp, woven, new ArrayList<>()), game);
            List<String> flags = new ArrayList<>();
            flags.add("-Djava.class.path=" + cp);
            if (WovenManifest.hasBakedLuajit(woven)) flags.add("-Dpzluajit.stockJar=" + game.toAbsolutePath());
            addGuard(flags, aot);
            return new JvmJson.Edit("aot", flags, a -> aotFlag(a) || a.startsWith("-Djava.class.path=") || a.startsWith("-Dpzluajit.stockJar="));
        } catch (Throwable ex) {
            Log.say("wovenJar: launcher left alone: " + ex);
            return undo("aot");
        }
    }

    private static JvmJson.Edit aotStep(String json, AotPaths aot) {
        try {
            boolean on = Settings.flag("aotCache");
            Path cache = aot.dir().resolve("client.aot"), state = cache.resolveSibling("client.aot.state");
            if (!on) return undo("aot");
            Path wovenDir = aot.dir().resolveSibling("woven");
            if (LuajitCoord.guardsAot(wovenDir)) { Log.say("aotCache: off while pz-luajit is installed (an AOT argument makes it run stock); luajitMode=off or a baked woven.jar brings it back"); return undo("aot"); }
            if (!knownFlag("AOTCache") || !knownFlag("AOTCacheOutput")) { Log.say("aotCache: this JVM has no AOT cache flags"); return undo("aot"); }
            String cp = aotClasspath(json);
            if (cp == null) { Log.say("aotCache: off, the launcher classpath holds a directory besides '.' (the JVM cannot create an AOT cache with one)"); return undo("aot"); }
            if (looseClasses(aot.installed()[0].getParent())) { Log.say("aotCache: off, the game folder holds loose class files (they load through '.', which the cache form drops)"); return undo("aot"); }
            Path woven = wovenFor(Settings.flag("wovenJar"), aot.dir());
            boolean unified = woven != null && WovenManifest.isUnified(woven);
            if ((woven != null || Settings.flag("aotUnsigned")) && !unified) {
                Path game = aot.installed()[0], copy = aot.dir().resolve("game-unsigned.jar");
                if (!UnsignedJar.usable(game, copy, System.getProperty("java.class.path"))) return undo("aot");
                cp = UnsignedJar.swap(cp, game.getFileName().toString(), copy);
            }
            Aot running = Aot.LOOSE;
            List<String> launchArgs = java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments();
            if (isAotRecording(launchArgs)) running = Aot.RECORD;
            else if (launchArgs.stream().anyMatch(a -> a.startsWith("-XX:AOTCache="))) running = Aot.USE;
            Path[] inputs = aot.installed();
            if (woven != null) {
                List<Path> added = new ArrayList<>();
                cp = withZombieBuddy(wovenClasspath(cp, woven, added), Path.of(me.zed_0xff.zombie_buddy.Patch.class.getProtectionDomain().getCodeSource().getLocation().toURI()), added);
                inputs = Arrays.copyOf(inputs, inputs.length + added.size());
                for (int i = 0; i < added.size(); i++) inputs[inputs.length - added.size() + i] = added.get(i);   // a new jar, cache or mod list records again
                cp = watched(cp, WovenManifest.manifestOf(woven), aot.dir().resolve(WovenJar.STAMP));
            }
            String fp = fingerprint(inputs);
            Files.createDirectories(cache.getParent());
            int tries = 0;   // state file: the fingerprint, then the number of record launches since the cache was last good
            String stateText = Files.isRegularFile(state) ? Files.readString(state) : null;
            boolean fpMatch = stateText != null && stateText.startsWith(fp)
                && (stateText.length() == fp.length() || stateText.charAt(fp.length()) == '\n');
            if (fpMatch) {
                int nl = stateText.indexOf('\n');
                if (nl >= 0 && nl + 1 < stateText.length()) tries = Integer.parseInt(stateText.substring(nl + 1).trim());
            }
            tries = countRecord(tries, running);
            boolean cacheExists = Files.isRegularFile(cache);
            boolean fileOk = cacheExists && tries >= 0 && fpMatch;
            boolean ok = cacheGood(fileOk, running, running == Aot.USE ? sharingOn() : null);
            boolean twoStep = Settings.flag("aotTwoStep"), pending = false;
            if (twoStep && running == Aot.RECORD) AotAssemble.armOnExit(cache.getParent());
            else if (twoStep && !cacheExists && fpMatch && AotAssemble.pending(cache.getParent())) {
                AotAssemble.assembleIfPending(cache.getParent());
                pending = true;   // the next launch uses it; recording again now would throw this recording away
            }
            if (twoStep && running == Aot.USE && !cacheExists && !pending) Log.say("aotCache: no usable cache yet, recording again; if building it failed, the reason is in " + cache + ".create.log");
            if (twoStep && java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream().anyMatch(b -> b.getName().contains("ZGC")))
                Log.say("aotCache: ZGC leaves the archived heap and the method profiles out of the cache; gcMode=g1 gives the full gain");
            if (fileOk && !ok) Log.say("aotCache: this launch ran without the cache (the JVM rejected it), recording again");
            ok = usableWhileTraining(ok, Settings.flag("aotTraining"), running);
            if (ok && running == Aot.USE) tries = 0;
            Files.writeString(state, fp + "\n" + tries);
            if (!ok) { try { Files.deleteIfExists(cache); } catch (java.io.IOException io) { /* mapped on Windows: the next loose launch deletes it */ } }
            if (tries >= MAX_RECORDS) { Log.say("aotCache: " + tries + " record launches gave no usable cache (no normal exit, or the JVM rejected it each time); off until a game file changes"); return undo("aot"); }
            // With the woven jar the cache is linked (that keeps the method profiles, about 12 s of the start). Linking loads the jar's classes before
            // our preload, where its fallback cannot reach them: the JVM must refuse an outdated cache itself (watched(), WovenJar's stamp).
            Aot next = nextAot(true, foreignAot(json), System.getProperty("pzbutter.harness") != null, running, ok || pending);
            // not while recording: the JVM then parses that jar's 3 MB of signatures (about 5 s) and could not open its log in a deleted folder anyway
            JvmJson.Edit edit = aotEdit(next, cache, (woven == null || !twoStep) && Settings.flag("aotNoIndy"),   // one-step assembly has no JDK 25 lambda workaround and no trial start
                     next == Aot.USE ? withGame(cp, aot.installed()[0]) : cp, twoStep);
            if (woven != null && !edit.add().isEmpty()) {
                List<String> more = new ArrayList<>(edit.add());
                boolean baked = WovenManifest.hasBakedLuajit(woven);
                if (baked) more.add("-Dpzluajit.stockJar=" + aot.installed()[0].toAbsolutePath());
                addGuard(more, aot);
                return new JvmJson.Edit(edit.marker(), more, a -> edit.playerHas().test(a) || baked && a.startsWith("-Dpzluajit.stockJar="));
            }
            return edit;
        } catch (Throwable ex) {
            Log.say("aotCache: left alone: " + ex);
            return undo("aot");
        }
    }

    static final int MAX_RECORDS = 3;

    /** A waiting training run needs a recording launch, so outside one a good cache is given up. */
    static boolean usableWhileTraining(boolean ok, boolean waiting, Aot running) {
        return ok && !(waiting && running != Aot.RECORD);
    }

    static boolean recordCounted;

    /** One recording launch is one attempt, however often the launcher is rewritten in it. */
    static synchronized int countRecord(int tries, Aot running) {
        if (running != Aot.RECORD || recordCounted) return tries;
        recordCounted = true;
        return tries + 1;
    }
}

package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * wovenJarMods (Plan 38c M2, off): installed Java mods' jars on the launcher class path, after the game's, so the AOT cache
 * can hold their classes (ZombieBuddy appends them at run time, which the cache never holds).
 * <p>The first frame records the jars ZombieBuddy accepted, in its load order (preload mods first, then the game's mod list),
 * with our own SHA-256 and ZombieBuddy's hash, in woven/mods.txt. Every start checks each again before the launcher edit
 * (owner 2026-12-03: "recheck at start"): the file still has that SHA-256, the mod is still in ZombieBuddy's mod set, and
 * ZombieBuddy's approval store still says yes for that jar. A jar that fails is left out of the launcher (logged), so it is
 * gone from the class path at the next launch; this launch it stays on the path, and nothing loads its classes unless
 * allowed code asks (ZombieBuddy does not load a refused or inactive mod).
 */
final class ModJars {
    private ModJars() {}

    /** One accepted jar: mod id, file, our SHA-256 of it, ZombieBuddy's hash (the key of its approval store). */
    record Entry(String id, Path jar, String sha256, String zbHash) {}

    /** What ZombieBuddy reports for one jar (Loader$JavaModLoadState, flattened). */
    record State(String id, Path jar, String zbHash, Boolean decision, boolean preload) {}

    // ---- decisions (pure) ----

    /** Accepted jars in ZombieBuddy's append order: preload mods first, then the game's mod list order; unknown ids last, by id. */
    static List<Entry> ordered(List<State> states, List<String> modOrder, Function<Path, String> sha) {
        List<State> ok = new ArrayList<>();
        for (State s : states) if (Boolean.TRUE.equals(s.decision()) && s.jar() != null && s.id() != null) ok.add(s);
        Comparator<State> byList = Comparator.comparingInt(s -> { int i = modOrder.indexOf(s.id()); return i < 0 ? Integer.MAX_VALUE : i; });
        ok.sort(Comparator.comparing((State s) -> !s.preload()).thenComparing(byList).thenComparing(State::id).thenComparing(s -> s.jar().toString()));
        List<Entry> out = new ArrayList<>();
        for (State s : ok) {
            String h = sha.apply(s.jar());
            if (h != null) out.add(new Entry(s.id(), s.jar(), h, s.zbHash()));
        }
        return out;
    }

    /** The saved entries still allowed: same SHA-256, mod still active, approval still given. Each one left out is named in {@code dropped}. */
    static List<Entry> recheck(List<Entry> saved, Set<String> active, BiPredicate<String, String> approved,
                               Function<Path, String> sha, List<String> dropped) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : saved) {
            String why = null;
            if (active == null || !active.contains(e.id())) why = "mod not active";
            else if (!e.sha256().equals(sha.apply(e.jar()))) why = "jar changed or missing";
            else if (!approved.test(e.id(), e.zbHash())) why = "not approved in ZombieBuddy";
            if (why == null) out.add(e); else dropped.add(e.id() + " (" + e.jar().getFileName() + "): " + why);
        }
        return out;
    }

    /** The launcher class path with the jars after it (the place ZombieBuddy appends them). */
    static String appendTo(String cp, List<Path> jars, String sep) {
        StringBuilder b = new StringBuilder(cp);
        for (Path p : jars) b.append(sep).append(p);
        return b.toString();
    }

    static void write(Path f, List<Entry> es) throws java.io.IOException {
        StringBuilder b = new StringBuilder("# wovenJarMods: id <TAB> sha256 <TAB> ZombieBuddy hash <TAB> jar, in load order\n");
        for (Entry e : es) b.append(e.id()).append('\t').append(e.sha256()).append('\t').append(e.zbHash()).append('\t').append(e.jar()).append('\n');
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, b);
        Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static List<Entry> read(Path f) throws java.io.IOException {
        List<Entry> out = new ArrayList<>();
        if (!Files.isRegularFile(f)) return out;
        for (String l : Files.readAllLines(f)) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] p = l.split("\t", 4);
            if (p.length == 4) out.add(new Entry(p[0], Path.of(p[3]), p[1], p[2]));
        }
        return out;
    }

    /** The jar of every -javaagent argument but our own guard's (game folder relative paths resolve against the working folder, as the JVM does). */
    static List<Path> agentJars(List<String> jvmArgs) {
        var out = new ArrayList<Path>();
        for (String a : jvmArgs) {
            if (!a.startsWith("-javaagent:")) continue;
            int eq = a.indexOf('=');
            Path jar = Path.of(a.substring("-javaagent:".length(), eq < 0 ? a.length() : eq));
            if (!jar.endsWith(WovenGuard.JAR)) out.add(jar);   // written from the running PZButter.jar: never older than it
        }
        return out;
    }

    /**
     * True when the mod jar holds a class an agent jar holds too. On the launcher's class path the mod jar would come before the agent's,
     * so a mod copy that is older than the installed agent would answer for it (pz-luajit: NoSuchMethodError at the first Event).
     */
    static boolean sharesClass(Path modJar, List<Path> agents) {
        for (Path agent : agents) {
            try (var a = new java.util.jar.JarFile(agent.toFile(), false); var m = new java.util.jar.JarFile(modJar.toFile(), false)) {
                if (m.stream().anyMatch(e -> e.getName().endsWith(".class") && !e.getName().endsWith("module-info.class") && a.getEntry(e.getName()) != null)) return true;
            } catch (Exception x) {
                // unreadable: nothing to compare, the jar stays as recorded
            }
        }
        return false;
    }

    static String sha256(Path f) {
        try (var in = Files.newInputStream(f)) {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }

    // ---- the game and ZombieBuddy (reflection; null or empty when unreadable, which leaves every jar out) ----

    static Path file(Path wovenDir) { return wovenDir.resolve("mods.txt"); }

    /** The mods whose jars ZombieBuddy accepted this launch, as seen at the first frame; the exit-time launcher edit asks it (ZombieBuddy's own set is not readable that late: every jar was left out). */
    private static volatile Set<String> activeAtRecord;

    /** First frame: record the accepted jars in load order. True when the list changed (the launcher edit runs again). */
    static boolean record(Path wovenDir) {
        try {
            List<String> order = new ArrayList<>(zombie.ZomboidFileSystem.instance.getModIDs());
            List<Entry> now = new ArrayList<>(ordered(zbStates(), order, ModJars::sha256));
            var agents = agentJars(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
            now.removeIf(e -> {
                boolean shadows = sharesClass(e.jar(), agents);
                if (shadows) Log.say("wovenJarMods: " + e.id() + " left off the class path: a -javaagent jar holds the same classes");
                return shadows;
            });
            Set<String> ids = new java.util.HashSet<>();
            for (Entry e : now) ids.add(e.id());
            activeAtRecord = ids;
            Path f = file(wovenDir);
            if (now.equals(read(f))) return false;
            write(f, now);
            Log.say("wovenJarMods: " + now.size() + " mod jar(s) recorded for the launcher");
            return true;
        } catch (Throwable t) {
            Log.say("wovenJarMods: jars not recorded: " + t);
            return false;
        }
    }

    /** ZombieBuddy runs a preload mod whether or not the game's mod list has it, so an accepted one counts as active. */
    static Set<String> withPreload(Set<String> active, List<State> states) {
        if (active == null) return null;
        Set<String> out = new java.util.HashSet<>(active);
        for (State s : states) if (s.preload() && Boolean.TRUE.equals(s.decision()) && s.id() != null) out.add(s.id());
        return out;
    }

    /** Every start, before the launcher edit: the recorded jars that pass the recheck, in order. */
    static List<Path> forLauncher(Path wovenDir) {
        try {
            List<String> dropped = new ArrayList<>();
            Set<String> act = activeAtRecord != null ? activeAtRecord : ZbAccess.modSet();
            Log.say("wovenJarMods: active mods read from " + (activeAtRecord != null ? "the first frame" : "ZombieBuddy") + ": " + (act == null ? "unreadable" : act.size() + " ids"));
            try { act = withPreload(act, zbStates()); } catch (Throwable t) { Log.say("wovenJarMods: preload mods unreadable: " + t); }
            // R-310 full list (2026-12-17): ZombieBuddy lets a jar in through trusted_authors or a preload signature without writing a
            // True to its store, and the store keeps stale False entries for the same hash, so "the store says no" dropped 26 jars that were
            // running (ViewpointAudioSync included) and the woven jar never served. An entry is recorded only for a jar ZombieBuddy accepted,
            // and recheck still demands the same SHA-256 and an active mod; a decision revoked later is cleared by deleting the woven folder.
            List<Entry> ok = recheck(read(file(wovenDir)), act, (id, h) -> true, ModJars::sha256, dropped);
            for (String d : dropped) Log.say("wovenJarMods: left out " + d);
            List<Path> out = new ArrayList<>();
            for (Entry e : ok) out.add(e.jar());
            return out;
        } catch (Throwable t) {
            Log.say("wovenJarMods: no mod jars on the launcher: " + t);
            return List.of();
        }
    }

    static List<State> zbStates() throws Exception { return ZbAccess.activeJavaMods(); }

    /** ZombieBuddy's approval store, read as it is now: (mod id, jar hash) approved. Unreadable: nothing approved. */
    static BiPredicate<String, String> zbApprovals() { return ZbAccess.modApprovals(); }
}

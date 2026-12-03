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

    /** First frame: record the accepted jars in load order. True when the list changed (the launcher edit runs again). */
    static boolean record(Path wovenDir) {
        try {
            List<String> order = new ArrayList<>(zombie.ZomboidFileSystem.instance.getModIDs());
            List<Entry> now = ordered(zbStates(), order, ModJars::sha256);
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

    /** Every start, before the launcher edit: the recorded jars that pass the recheck, in order. */
    static List<Path> forLauncher(Path wovenDir) {
        try {
            List<String> dropped = new ArrayList<>();
            List<Entry> ok = recheck(read(file(wovenDir)), ZbAccess.modSet(), zbApprovals(), ModJars::sha256, dropped);
            for (String d : dropped) Log.say("wovenJarMods: left out " + d);
            List<Path> out = new ArrayList<>();
            for (Entry e : ok) out.add(e.jar());
            return out;
        } catch (Throwable t) {
            Log.say("wovenJarMods: no mod jars on the launcher: " + t);
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    static List<State> zbStates() throws Exception {
        Class<?> loader = Class.forName("me.zed_0xff.zombie_buddy.Loader", false, ClassLoader.getSystemClassLoader());
        var m = loader.getDeclaredMethod("getActiveJavaMods");
        m.setAccessible(true);
        int preload = Class.forName("me.zed_0xff.zombie_buddy.ModFlags", false, loader.getClassLoader()).getField("MF_PRELOAD").getInt(null);
        List<State> out = new ArrayList<>();
        for (Object s : (List<Object>) m.invoke(null)) {
            Class<?> c = s.getClass();
            Object flags = accessor(c, "flags").invoke(s);
            boolean pre = flags != null && (((Number) accessor(flags.getClass(), "value").invoke(flags)).intValue() & preload) != 0;
            out.add(new State((String) accessor(c, "id").invoke(s), (Path) accessor(c, "jarPath").invoke(s),
                (String) accessor(c, "sha256").invoke(s), (Boolean) accessor(c, "decision").invoke(s), pre));
        }
        return out;
    }

    /** ZombieBuddy's approval store, read as it is now: (mod id, jar hash) approved. Unreadable: nothing approved. */
    static BiPredicate<String, String> zbApprovals() {
        try {
            Class<?> store = Class.forName("me.zed_0xff.zombie_buddy.ModApprovalsStore", false, ClassLoader.getSystemClassLoader());
            var load = store.getDeclaredMethod("load");
            load.setAccessible(true);
            Object data = load.invoke(null);
            List<?> mods = (List<?>) data.getClass().getField("mods").get(data);
            Set<String> yes = new java.util.HashSet<>();
            for (Object e : mods) {
                Class<?> c = e.getClass();
                if (c.getField("decision").getBoolean(e)) yes.add(c.getField("id").get(e) + "\t" + c.getField("jarHash").get(e));
            }
            return (id, hash) -> yes.contains(id + "\t" + hash);
        } catch (Throwable t) {
            Log.say("wovenJarMods: ZombieBuddy's approvals cannot be read, no mod jar is kept: " + t);
            return (id, hash) -> false;
        }
    }

    private static java.lang.reflect.Method accessor(Class<?> c, String name) throws NoSuchMethodException {
        var m = c.getDeclaredMethod(name);
        m.setAccessible(true);
        return m;
    }
}

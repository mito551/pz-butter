package pzbutter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * bootCanonCache (C-290): the canonical paths of the game's mod folders (ZomboidFileSystem$PZFolder.set), kept between boots.
 * Under Wine one getCanonicalFile costs ~3 ms (a server round trip per path part), ~10 s per boot on a large list. An entry is
 * the strings the game computed, replayed while every folder above the canonical path has the modification time it had when
 * the entry was recorded (a rename or case change inside a folder changes that folder's time). Anything else: the game's code.
 */
public final class CanonCache {
    private CanonCache() {}

    public static final Guard guard = new Guard("bootCanonCache");
    /** Tests switch this off: the cache only acts under Wine, where it pays. */
    static volatile boolean wineOnly = true;

    public record Hit(String canon, String canonUri, String lowerUri) {}
    private record Entry(Hit hit, long stamp) {}

    private static final String HEADER = "canon\t1";
    private static final Map<String, Entry> saved = new ConcurrentHashMap<>(), used = new ConcurrentHashMap<>();
    private static final Map<String, Long> times = new ConcurrentHashMap<>();
    private static final AtomicLong hits = new AtomicLong(), misses = new AtomicLong();
    private static volatile boolean loaded, dirty;

    static boolean on() { return guard.on && (!wineOnly || Wine.detected()); }

    static Path file() { return Dirs.out("cache/canon.tsv").toPath(); }

    static void reset() {
        saved.clear(); used.clear(); times.clear();
        hits.set(0); misses.set(0);
        loaded = dirty = false;
    }

    static synchronized void ensureLoaded() { if (!loaded) load(file()); }

    /** Reads the file; any fault leaves the cache empty. */
    static synchronized void load(Path f) {
        loaded = true;
        saved.clear();
        try {
            if (!Files.isRegularFile(f)) return;
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals(HEADER)) return;
            var in = new java.util.HashMap<String, Entry>();
            for (String line : lines.subList(1, lines.size())) {
                String[] p = line.split("\t", -1);
                if (p.length != 6 || !p[0].equals("P")) return;
                in.put(p[1], new Entry(new Hit(p[2], p[3], p[4]), Long.parseLong(p[5])));
            }
            saved.putAll(in);
        } catch (Throwable t) { saved.clear(); }
    }

    /** The folder's modification time, read once per boot. */
    private static long time(String dir) { return times.computeIfAbsent(dir, d -> new File(d).lastModified()); }

    /**
     * The times of {@code canon} itself and its parent folder. A rename inside either changes one of them; a renamed folder further up
     * takes the path away (a missing path's time is 0). Not every folder above: Steam and the game write into steamapps and Zomboid on
     * every launch, which made all 4306 entries miss in R-293.
     * ponytail: a case-only rename further up keeps the stale case (Wine finds the path either way); rare, and only a string's case.
     */
    static long stamp(String canon) {
        File f = new File(canon), p = f.getParentFile();
        return (time(f.getPath()) * 1_000_003L + (p == null ? 0 : time(p.getPath()))) * 31 + 2;
    }

    /** The recorded answer for this absolute path while its folders are unchanged, else null. */
    public static Hit hit(String abs) {
        Entry e = used.get(abs);   // asked for or recorded earlier this boot (the game calls loadMods several times)
        if (e == null) e = saved.get(abs);
        if (e == null || stamp(e.hit().canon()) != e.stamp()) { misses.incrementAndGet(); return null; }
        used.put(abs, e);
        hits.incrementAndGet();
        return e.hit();
    }

    public static void record(String abs, String canon, String canonUri, String lowerUri) {
        if (abs.indexOf('\t') >= 0 || abs.indexOf('\n') >= 0 || canon.indexOf('\n') >= 0) return;
        used.put(abs, new Entry(new Hit(canon, canonUri, lowerUri), stamp(canon)));
        dirty = true;
    }

    /** Writes the entries asked for or recorded this boot (the rest are dropped). False when nothing changed or the write failed. */
    static synchronized boolean save(Path f) {
        if (!dirty && used.size() == saved.size()) return false;
        try {
            var lines = new ArrayList<String>(used.size() + 1);
            lines.add(HEADER);
            for (var e : new java.util.TreeMap<>(used).entrySet()) {
                Hit h = e.getValue().hit();
                lines.add("P\t" + e.getKey() + "\t" + h.canon() + "\t" + h.canonUri() + "\t" + h.lowerUri() + "\t" + e.getValue().stamp());
            }
            Files.createDirectories(f.getParent());
            Path part = f.resolveSibling(f.getFileName() + ".part");
            Files.write(part, lines, StandardCharsets.UTF_8);
            Files.move(part, f, StandardCopyOption.REPLACE_EXISTING);
            saved.clear();
            saved.putAll(used);
            dirty = false;
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Main menu and world entry: save when something changed, and say what the cache did. */
    public static void checkpoint(String why) {
        if (!on() || !loaded) return;
        long h = hits.get(), m = misses.get();
        boolean wrote = save(file());
        Log.say("bootCanonCache: " + h + " hits, " + m + " misses, " + used.size() + " kept" + (wrote ? ", saved" : "") + " (" + why + ")");
    }
}

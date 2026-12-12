package pzbutter;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * bootNativeList (C-291): under Wine, bootDirCache's tables come from the Linux {@code find}, started through {@code Z:\bin\sh},
 * instead of a Java walk. Every Wine file call is a round trip to the one wineserver (Java File.list of the Workshop folder:
 * 11 s; find: 4.3 s for all 173k entries, off the game's threads). Wine gives no handle for a Linux process, so the listing
 * comes back through a file in /tmp. The tables follow BootDirs.walk's rules (links, odd names and names that fold together
 * taint the root) and Wine's list order (names sorted by their upper case). A root find could not list is walked in Java.
 */
public final class WineList {
    private WineList() {}

    public static final Guard guard = new Guard("bootNativeList");
    static volatile long timeoutMs = 8000;

    private static final String SCRIPT = String.join("\n",
        "while IFS= read -r r; do",
        "  find \"$r\" -printf '%y\\t%p\\0' 2>/dev/null",
        "  printf 'rc=%s\\t%s\\0' \"$?\" \"$r\"",
        "done < \"$1\" > \"$2.tmp\"",
        "mv \"$2.tmp\" \"$2\"", "");

    /** The roots find can list (Z: paths without a quote or a line break), as Unix paths. */
    static List<String> unixRoots(List<String> winRoots) {
        var out = new ArrayList<String>();
        for (String w : winRoots) {
            String u = Wine.unixPath(w);
            if (u != null && u.indexOf('\n') < 0 && !out.contains(u)) out.add(u);
        }
        return out;
    }

    /** The tables find made, by BootDirs key of the root; a root missing from the map is left to the Java walk. Null: none listed. */
    static Map<String, BootDirs.Table> list(List<String> winRoots) {
        List<String> roots = unixRoots(winRoots);
        if (roots.isEmpty()) return null;
        String tag = "pzbutter-list-" + ProcessHandle.current().pid() + "-" + System.nanoTime();
        Path script = Path.of(Wine.winPath("/tmp/" + tag + ".sh")), rootsFile = Path.of(Wine.winPath("/tmp/" + tag + ".roots"));
        Path out = Path.of(Wine.winPath("/tmp/" + tag + ".bin"));
        try {
            Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);
            Files.writeString(rootsFile, String.join("\n", roots) + "\n", StandardCharsets.UTF_8);
            long t0 = System.nanoTime();
            try {
                new ProcessBuilder(Wine.winPath("/bin/sh"), "/tmp/" + tag + ".sh", "/tmp/" + tag + ".roots", "/tmp/" + tag + ".bin")
                    .redirectInput(ProcessBuilder.Redirect.from(new File("NUL")))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();   // never waited on: Wine has no handle for it (waitFor throws)
            } catch (java.io.IOException ignored) {}
            byte[] got = await(out, timeoutMs);
            if (got == null) { Log.say("bootNativeList: no listing after " + timeoutMs + " ms: the Java walk"); return null; }
            var m = parse(got, winRoots);
            Log.say("bootNativeList: " + m.size() + " of " + roots.size() + " roots listed in " + (System.nanoTime() - t0) / 1_000_000 + " ms (" + got.length / 1024 + " KiB)");
            return m;
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        } finally {
            for (Path p : new Path[] {script, rootsFile, out}) try { Files.deleteIfExists(p); } catch (Throwable ignored) {}
        }
    }

    /** The file's bytes once it exists (the script moves it into place whole), or null after {@code ms}. */
    static byte[] await(Path out, long ms) throws Exception {
        long end = System.nanoTime() + ms * 1_000_000;
        while (!Files.isRegularFile(out)) {
            if (System.nanoTime() > end) return null;
            Thread.sleep(5);
        }
        return Files.readAllBytes(out);
    }

    /** The listing as tables, keyed like BootDirs (the Wine path of each root). Roots without an "rc=0" record are left out. */
    static Map<String, BootDirs.Table> parse(byte[] listing, List<String> winRoots) {
        var byUnix = new HashMap<String, String>();
        for (String w : winRoots) { String u = Wine.unixPath(w); if (u != null) byUnix.put(u, w); }
        var out = new HashMap<String, BootDirs.Table>();
        String text = new String(listing, StandardCharsets.UTF_8);
        String root = null;
        BootDirs.Table t = null;
        Map<String, List<BootDirs.Entry>> dirs = null;
        Map<String, HashSet<String>> keys = null;
        int start = 0;
        for (int end; (end = text.indexOf('\0', start)) >= 0; start = end + 1) {
            String rec = text.substring(start, end);
            int tab = rec.indexOf('\t');
            if (tab < 0) { root = null; continue; }
            String head = rec.substring(0, tab), path = rec.substring(tab + 1);
            if (head.startsWith("rc=")) {
                String w = byUnix.get(path);
                if (path.equals(root) && head.equals("rc=0") && w != null && t != null) {
                    if (!t.tainted) for (var e : dirs.entrySet()) {
                        e.getValue().sort((a, b) -> a.name().toUpperCase(Locale.ROOT).compareTo(b.name().toUpperCase(Locale.ROOT)));
                        t.dirs.put(e.getKey(), e.getValue().toArray(new BootDirs.Entry[0]));
                    }
                    if (t.tainted) t.dirs.clear();
                    out.put(BootDirs.key(w), t);
                }
                root = null;
                continue;
            }
            if (root == null) {   // a root's first record is the root itself
                root = path;
                t = new BootDirs.Table();
                dirs = new LinkedHashMap<>();
                keys = new HashMap<>();
                if (!head.equals("d")) t.tainted = true;
                else dirs.put(BootDirs.key(Wine.winPath(path)), new ArrayList<>());
                continue;
            }
            if (t.tainted) continue;
            int slash = path.lastIndexOf('/');
            String parent = path.substring(0, slash), name = path.substring(slash + 1);
            boolean dir = head.equals("d");
            if (!(dir || head.equals("f")) || !okName(name)) { t.tainted = true; continue; }
            String pk = BootDirs.key(Wine.winPath(parent));
            List<BootDirs.Entry> es = dirs.get(pk);
            if (es == null || !keys.computeIfAbsent(pk, k -> new HashSet<>()).add(BootDirs.key(name))) { t.tainted = true; continue; }   // folded names, or an entry outside a listed folder
            es.add(new BootDirs.Entry(name, dir));
            if (dir) dirs.put(BootDirs.key(Wine.winPath(path)), new ArrayList<>());
        }
        return out;
    }

    private static boolean okName(String name) {
        try { return ModScanPatches.okName(Path.of(name)); } catch (Throwable t) { return false; }
    }
}
